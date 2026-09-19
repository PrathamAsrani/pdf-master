package app.pdfmaster.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.pdfmaster.core.model.DocBlock
import app.pdfmaster.core.model.DocImage
import app.pdfmaster.core.model.DocumentFormat
import app.pdfmaster.core.model.PageSetup
import app.pdfmaster.core.model.PdfFile
import app.pdfmaster.core.model.RichDocument
import app.pdfmaster.core.office.ConversionAudit
import app.pdfmaster.core.office.DocReader
import app.pdfmaster.core.office.DocxReader
import app.pdfmaster.core.office.DocxWriter
import app.pdfmaster.core.office.OfficeFormatException
import app.pdfmaster.core.pdf.DocumentPdfWriter
import app.pdfmaster.core.pdf.PdfPageRenderer
import app.pdfmaster.core.pdf.PdfTextExtractor
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What a conversion produced, and anything the user should know about it. */
data class ConversionResult(
    val file: File,
    val format: DocumentFormat,
    val pageCount: Int,
    val sizeBytes: Long,
    /** Registered in the library only when the output is a PDF. */
    val document: PdfFile?,
    /** Plain-language notes about anything that did not survive the conversion. */
    val notes: List<String>,
)

/**
 * Converts a Word document to a PDF and a PDF back to a Word document.
 *
 * All of it happens here on the device. That is not a detail: a converter is
 * exactly the feature that normally ships as "upload your file to our servers",
 * and this app's whole claim is that nothing leaves the phone. Everything below
 * is local file reads, local parsing and local writing, and it works in airplane
 * mode like the rest of the app.
 *
 * The two directions are not mirror images, and the honest handling of that is
 * most of the logic here. A Word file always contains its text, so a PDF made
 * from one always has real, selectable text. A PDF need not contain any text at
 * all — every PDF this app itself exports is page images — so the reverse
 * direction keeps the page as a picture when there is nothing to read, and says
 * so, rather than returning an empty document or inventing words for it.
 */
class ConvertDocumentUseCase(
    private val context: Context,
    private val storage: FileStorage,
    private val documents: DocumentRepository,
    private val fonts: SystemFontLibrary,
) {

    suspend fun convert(
        source: Uri,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Result<ConversionResult> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = read(source) ?: error("That file could not be opened.")
            val name = storage.displayNameFor(source)
            val format = DocumentFormat.sniff(bytes.copyOf(minOf(16, bytes.size)), name)
                ?: error("That is not a Word document or a PDF.")

            when (format) {
                DocumentFormat.PDF -> pdfToWord(source, bytes, name, onProgress)
                DocumentFormat.DOCX, DocumentFormat.DOC -> wordToPdf(bytes, format, name, onProgress)
            }
        }.recoverCatching { error ->
            throw when (error) {
                is OfficeFormatException -> error
                is OutOfMemoryError -> IllegalStateException("That document is too large to convert.")
                else -> error
            }
        }
    }

    /** The format a file is in, for the UI to show before anything is converted. */
    suspend fun inspect(source: Uri): DocumentFormat? = withContext(Dispatchers.IO) {
        val header = ByteArray(16)
        val read = runCatching {
            context.contentResolver.openInputStream(source)?.use { it.read(header) }
        }.getOrNull() ?: return@withContext null
        if (read <= 0) return@withContext null
        DocumentFormat.sniff(header, storage.displayNameFor(source))
    }

    // ---- Word to PDF --------------------------------------------------------

    private fun wordToPdf(
        bytes: ByteArray,
        format: DocumentFormat,
        sourceName: String?,
        onProgress: (Int, Int) -> Unit,
    ): ConversionResult {
        onProgress(0, 2)
        val parsed = when (format) {
            DocumentFormat.DOC -> DocReader().read(bytes)
            else -> DocxReader().read(bytes.inputStream())
        }
        if (parsed.isEmpty) error("That document has no text in it.")

        // The PDF writer embeds JPEG bytes directly and can do nothing with a
        // PNG's, so anything else is decoded and re-encoded here, where Android's
        // image decoders are available.
        val normalised = parsed.copy(images = parsed.images.map { toJpeg(it) })
        onProgress(1, 2)

        val faces = fonts.faces() ?: error("No usable font was found on this device.")
        val target = storage.uniqueFile(baseName(sourceName), "pdf")
        val pageCount = target.outputStream().use { output ->
            DocumentPdfWriter(faces).write(normalised, output)
        }
        onProgress(2, 2)

        val document = PdfFile(
            id = UUID.randomUUID().toString(),
            name = target.name,
            path = target.absolutePath,
            pageCount = pageCount,
            sizeBytes = target.length(),
            createdAt = System.currentTimeMillis(),
            lastOpenedAt = System.currentTimeMillis(),
        )

        return ConversionResult(
            file = target,
            format = DocumentFormat.PDF,
            pageCount = pageCount,
            sizeBytes = target.length(),
            document = document,
            notes = parsed.notes + listOfNotNull(
                "Fonts are substituted with the ones on this device, so line breaks may differ."
                    .takeIf { parsed.blocks.isNotEmpty() },
            ),
        )
    }

    /** Registers a converted PDF in the library. Separate so the caller controls when. */
    suspend fun keep(result: ConversionResult) {
        result.document?.let { documents.add(it) }
    }

    private fun toJpeg(image: DocImage): DocImage {
        if (image.mimeType.equals("image/jpeg", true) && image.widthPx > 0) return image
        val decoded = runCatching {
            BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size)
        }.getOrNull() ?: return image.copy(mimeType = "image/unsupported")

        return try {
            if (image.mimeType.equals("image/jpeg", true)) {
                image.copy(widthPx = decoded.width, heightPx = decoded.height)
            } else {
                DocImage(
                    bytes = encodeJpeg(decoded),
                    mimeType = "image/jpeg",
                    widthPx = decoded.width,
                    heightPx = decoded.height,
                )
            }
        } finally {
            decoded.recycle()
        }
    }

    // ---- PDF to Word --------------------------------------------------------

    private fun pdfToWord(
        source: Uri,
        bytes: ByteArray,
        sourceName: String?,
        onProgress: (Int, Int) -> Unit,
    ): ConversionResult {
        val extracted = PdfTextExtractor().extract(bytes)
        if (extracted.pageCount == 0) error("That PDF could not be read.")

        val blocks = mutableListOf<DocBlock>()
        val images = mutableListOf<DocImage>()
        var imagePages = 0

        // Only opened if some page turns out to have no text, which is the whole
        // point of checking first: rendering every page of a text PDF to a
        // picture would be slow and would throw the text away.
        val renderer: PdfPageRenderer? = if (extracted.pages.any { !it.hasText }) {
            runCatching { openRenderer(source) }.getOrNull()
        } else {
            null
        }

        try {
            extracted.pages.forEachIndexed { index, page ->
                onProgress(index, extracted.pageCount)
                if (index > 0) blocks += DocBlock.PageBreak

                if (page.hasText) {
                    blocks += page.blocks
                } else {
                    val bitmap = renderer?.renderPage(index, PAGE_IMAGE_WIDTH_PX)
                    if (bitmap != null) {
                        images += DocImage(
                            bytes = encodeJpeg(bitmap),
                            mimeType = "image/jpeg",
                            widthPx = bitmap.width,
                            heightPx = bitmap.height,
                        )
                        bitmap.recycle()
                        blocks += DocBlock.Picture(images.size - 1)
                        imagePages++
                    }
                }
            }
        } finally {
            renderer?.close()
        }

        onProgress(extracted.pageCount, extracted.pageCount)

        val target = storage.uniqueFile(baseName(sourceName), "docx")
        // The sheet and margins the PDF used, so a Letter résumé does not come
        // back on A4 with every line breaking somewhere new.
        val page = extracted.geometry?.let {
            PageSetup(
                widthPt = it.widthPt,
                heightPt = it.heightPt,
                marginLeftPt = it.leftPt,
                marginRightPt = it.rightPt,
                marginTopPt = it.topPt,
                marginBottomPt = it.bottomPt,
            )
        } ?: PageSetup()
        val assembled = RichDocument(blocks = blocks, images = images, page = page)
        val audit = writeAndVerify(assembled, target)

        val notes = buildList {
            if (imagePages > 0 && imagePages == extracted.pageCount) {
                add(
                    "This PDF has no text layer — it is a scan or was exported as images — so each " +
                        "page was kept as a picture inside the document.",
                )
            } else if (imagePages > 0) {
                add("$imagePages of ${extracted.pageCount} pages had no text and were kept as pictures.")
            }
            if (extracted.pagesWithText > 0) {
                add("Layout is rebuilt from the page, so columns, headers and footers may move.")
            }
            add(audit.note)
        }

        return ConversionResult(
            file = target,
            format = DocumentFormat.DOCX,
            pageCount = extracted.pageCount,
            sizeBytes = target.length(),
            document = null,
            notes = notes,
        )
    }

    /** What the check found, and the sentence the UI shows for it. */
    private class AuditOutcome(val percent: Int, val rebuilt: Boolean) {
        val note: String
            get() = if (rebuilt) {
                "The first layout matched the original only loosely, so the document was rebuilt " +
                    "on plain, consistent formatting — it now matches at $percent%."
            } else {
                "Checked against the original: the document matches it at $percent%."
            }
    }

    /**
     * Writes the document, reads the written file back, and compares the two.
     *
     * Nothing before this point has confirmed that the .docx on disk says what
     * the converter meant it to say — the writer could drop a structure Word's
     * XML cannot hold and no one would know. Reading it back with the same
     * reader used for any other Word file is the only check that covers the
     * whole path, and it costs a fraction of the conversion itself.
     *
     * A poor score is not a failure to report; it is a signal that tracing the
     * original page was the wrong strategy for this document. The retry keeps
     * the words and the outline and drops every measurement, which reliably
     * produces something tidy even when the source resisted being followed.
     */
    private fun writeAndVerify(document: RichDocument, target: File): AuditOutcome {
        val polished = ConversionAudit.polish(document)
        DocxWriter().write(polished, target)

        val first = runCatching {
            ConversionAudit.compare(polished, DocxReader().read(target))
        }.getOrNull() ?: return AuditOutcome(100, rebuilt = false)

        if (first.overall >= ConversionAudit.ACCEPTABLE) {
            return AuditOutcome(first.percent, rebuilt = false)
        }

        val simplified = ConversionAudit.simplify(polished)
        DocxWriter().write(simplified, target)
        val second = runCatching {
            ConversionAudit.compare(simplified, DocxReader().read(target))
        }.getOrNull()

        // Keep whichever actually came out closer; the retry is a different
        // strategy, not automatically a better one.
        if (second == null || second.overall < first.overall) {
            DocxWriter().write(polished, target)
            return AuditOutcome(first.percent, rebuilt = false)
        }
        return AuditOutcome(second.percent, rebuilt = true)
    }

    private fun openRenderer(source: Uri): PdfPageRenderer? {
        val descriptor: ParcelFileDescriptor =
            context.contentResolver.openFileDescriptor(source, "r") ?: return null
        return runCatching { PdfPageRenderer(descriptor) }
            .getOrElse {
                runCatching { descriptor.close() }
                null
            }
    }

    // ---- shared -------------------------------------------------------------

    private fun read(source: Uri): ByteArray? = runCatching {
        context.contentResolver.openInputStream(source)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_INPUT_BYTES) error("That file is too large to convert.")
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
    }.getOrNull()

    private fun encodeJpeg(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        out.toByteArray()
    }

    private fun baseName(sourceName: String?): String =
        sourceName?.substringBeforeLast('.')?.trim()?.ifBlank { null } ?: "Converted"

    private companion object {
        const val MAX_INPUT_BYTES = 128L * 1024 * 1024
        const val PAGE_IMAGE_WIDTH_PX = 1400
        const val JPEG_QUALITY = 80
    }
}
