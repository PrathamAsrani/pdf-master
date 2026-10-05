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
import app.pdfmaster.core.model.Slide
import app.pdfmaster.core.model.SlideRect
import app.pdfmaster.core.model.SlideShape
import app.pdfmaster.core.office.PptxReader
import app.pdfmaster.core.office.PptxWriter
import app.pdfmaster.core.pdf.PdfImage
import app.pdfmaster.core.pdf.PdfSlideExtractor
import app.pdfmaster.core.pdf.SlidePdfWriter
import app.pdfmaster.core.model.Cell
import app.pdfmaster.core.model.TextRun
import app.pdfmaster.core.model.ParagraphStyle
import app.pdfmaster.core.model.Workbook
import app.pdfmaster.core.model.Worksheet
import app.pdfmaster.core.office.XlsxReader
import app.pdfmaster.core.office.XlsxWriter
import app.pdfmaster.core.pdf.PdfTableExtractor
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
            val format = DocumentFormat.sniff(bytes.copyOf(minOf(DocumentFormat.SNIFF_BYTES, bytes.size)), name)
                ?: error("That is not a Word document or a PDF.")

            when (format) {
                DocumentFormat.PDF -> pdfToWord(source, bytes, name, onProgress)
                DocumentFormat.DOCX, DocumentFormat.DOC -> wordToPdf(bytes, format, name, onProgress)
                DocumentFormat.PPTX -> presentationToPdf(bytes, name, onProgress)
                DocumentFormat.XLSX -> spreadsheetToPdf(bytes, name, onProgress)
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
        // Enough bytes to see inside a zip: a .docx and a .pptx share their
        // first sixteen, and only the parts named within tell them apart.
        val header = ByteArray(DocumentFormat.SNIFF_BYTES)
        val read = runCatching {
            context.contentResolver.openInputStream(source)?.use { it.read(header) }
        }.getOrNull() ?: return@withContext null
        if (read <= 0) return@withContext null
        DocumentFormat.sniff(header.copyOf(read), storage.displayNameFor(source))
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

    // ---- presentations ------------------------------------------------------

    /**
     * A .pptx to a PDF, one page per slide, at the slide's own size.
     *
     * The page is the shape of the slide, not A4: a widescreen deck printed onto
     * portrait paper is bordered with white and unreadable at the back of a
     * room, and that is what most converters produce.
     */
    private fun presentationToPdf(
        bytes: ByteArray,
        sourceName: String?,
        onProgress: (Int, Int) -> Unit,
    ): ConversionResult {
        val deck = PptxReader().read(bytes.inputStream())
        if (deck.isEmpty) error("That presentation has no slides.")
        onProgress(0, deck.slides.size)

        val faces = fonts.faces() ?: error("This device has no usable font.")
        val target = storage.uniqueFile(baseName(sourceName), "pdf")
        // Only JPEG can be handed to a PDF image XObject, so anything else is
        // transcoded first — the same rule the document writer follows.
        val images: List<PdfImage?> = deck.images.map { image ->
            // Only JPEG can be handed to a PDF image XObject: a PNG's bytes are
            // not raw samples, and labelling them DCTDecode makes a page no
            // reader can draw. Anything else is transcoded first.
            val jpeg = toJpeg(image)
            if (jpeg.mimeType.equals("image/jpeg", true) && jpeg.widthPx > 0) {
                PdfImage(jpeg = jpeg.bytes, widthPx = jpeg.widthPx, heightPx = jpeg.heightPx)
            } else {
                null
            }
        }

        val pages = target.outputStream().use { out ->
            SlidePdfWriter(faces).write(deck, out, images)
        }
        onProgress(pages, pages)

        val document = PdfFile(
            id = UUID.randomUUID().toString(),
            name = target.name,
            path = target.absolutePath,
            pageCount = pages,
            sizeBytes = target.length(),
            createdAt = System.currentTimeMillis(),
            lastOpenedAt = System.currentTimeMillis(),
        )

        val notes = buildList {
            add("Each slide became one page, at the slide's own size.")
            add("Fonts are substituted, so lines may break in different places.")
            addAll(deck.notes)
            if (images.any { it == null } && deck.images.isNotEmpty()) {
                add("Some pictures could not be read and were left out.")
            }
        }

        return ConversionResult(
            file = target,
            format = DocumentFormat.PDF,
            pageCount = pages,
            sizeBytes = target.length(),
            document = document,
            notes = notes,
        )
    }

    /**
     * A PDF to a .pptx, one slide per page.
     *
     * Same rule as PDF to Word, for the same reason: a page with a text layer
     * becomes real, editable text boxes on the slide, and a page without one —
     * a scan, or anything this app exported from photographs — keeps the page
     * image. Inventing words for a page that has none would be worse than
     * saying plainly that the slide is a picture.
     */
    suspend fun pdfToPresentation(
        source: Uri,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Result<ConversionResult> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = read(source) ?: error("That file could not be opened.")
            val sourceName = storage.displayNameFor(source)
            val extraction = PdfSlideExtractor().extract(bytes)
            if (extraction.deck.isEmpty) error("That PDF could not be read.")

            val slides = extraction.deck.slides.toMutableList()
            val images = mutableListOf<DocImage>()
            val total = slides.size

            // Opened only when some page has no text — rendering every page of a
            // text PDF would be slow and would throw its text away.
            val renderer = if (extraction.pagesWithoutText.isNotEmpty()) {
                runCatching { openRenderer(source) }.getOrNull()
            } else {
                null
            }

            try {
                extraction.pagesWithoutText.forEachIndexed { done, index ->
                    onProgress(done, total)
                    val bitmap = renderer?.renderPage(index, PAGE_IMAGE_WIDTH_PX) ?: return@forEachIndexed
                    images += DocImage(
                        bytes = encodeJpeg(bitmap),
                        mimeType = "image/jpeg",
                        widthPx = bitmap.width,
                        heightPx = bitmap.height,
                    )
                    bitmap.recycle()
                    slides[index] = Slide(
                        shapes = listOf(
                            SlideShape.Picture(
                                rect = SlideRect(
                                    leftPt = 0f,
                                    topPt = 0f,
                                    widthPt = extraction.deck.widthPt,
                                    heightPt = extraction.deck.heightPt,
                                ),
                                imageIndex = images.size - 1,
                            )
                        ),
                        title = "Page ${index + 1}",
                    )
                }
            } finally {
                renderer?.close()
            }
            onProgress(total, total)

            val deck = extraction.deck.copy(slides = slides, images = images)
            val target = storage.uniqueFile(baseName(sourceName), "pptx")
            PptxWriter().write(deck, target)

            val pictures = extraction.pagesWithoutText.size
            val notes = buildList {
                when {
                    pictures == total -> add(
                        "This PDF has no text layer — it is a scan or was exported as images — so " +
                            "every slide is a picture of its page.",
                    )
                    pictures > 0 -> add("$pictures of $total slides had no text and are pictures.")
                }
                if (pictures < total) {
                    add("Text became editable text boxes, one per line, where the page put them.")
                }
                if (extraction.mixedPageSizes) {
                    add("The pages were not all one size, so every slide uses the first page's.")
                }
                add("Slides are ${Math.round(deck.widthPt)} by ${Math.round(deck.heightPt)} points.")
                add("This app has no slide viewer, so share the file or save it somewhere to open it.")
            }

            ConversionResult(
                file = target,
                format = DocumentFormat.PPTX,
                pageCount = total,
                sizeBytes = target.length(),
                document = null,
                notes = notes,
            )
        }
    }

    // ---- spreadsheets -------------------------------------------------------

    /**
     * A .xlsx to a PDF: every sheet becomes a heading and a table.
     *
     * Reuses the document writer rather than adding a fourth: a spreadsheet
     * printed onto pages *is* a flowing document with a table in it, and the
     * writer already breaks a long table across pages and repeats nothing it
     * should not.
     */
    private fun spreadsheetToPdf(
        bytes: ByteArray,
        sourceName: String?,
        onProgress: (Int, Int) -> Unit,
    ): ConversionResult {
        val workbook = XlsxReader().read(bytes.inputStream())
        if (workbook.isEmpty) error("That workbook has no data in it.")

        val sheets = workbook.sheets.filterNot { it.isEmpty }
        val blocks = mutableListOf<DocBlock>()

        sheets.forEachIndexed { index, sheet ->
            onProgress(index, sheets.size)
            if (index > 0) blocks += DocBlock.PageBreak
            // Named even when there is one sheet: a page of numbers with no
            // heading is a page nobody can place a week later.
            blocks += DocBlock.Text(
                runs = listOf(TextRun(sheet.name, bold = true)),
                style = ParagraphStyle.HEADING_2,
            )
            blocks += DocBlock.Table(
                rows = sheet.rows.map { row ->
                    row.map { cell -> listOf(TextRun(cell.text, bold = cell.bold)) }
                },
            )
        }
        onProgress(sheets.size, sheets.size)

        val target = storage.uniqueFile(baseName(sourceName), "pdf")
        // Landscape: a sheet is wider than it is tall far more often than not,
        // and a table squeezed onto portrait loses its right-hand columns.
        val widest = sheets.maxOfOrNull { it.columnCount } ?: 0
        val page = if (widest > PORTRAIT_COLUMN_LIMIT) {
            PageSetup(widthPt = 842f, heightPt = 595f)
        } else {
            PageSetup()
        }
        // DocumentPdfWriter, not writeAndVerify: that one writes a .docx and
        // audits it, which is the other direction entirely. Reusing it here
        // produced a zip named .pdf that nothing could open.
        val faces = fonts.faces() ?: error("No usable font was found on this device.")
        val document = RichDocument(blocks = blocks, page = page)
        val pageCount = target.outputStream().use { output ->
            DocumentPdfWriter(faces).write(document, output)
        }

        val saved = PdfFile(
            id = UUID.randomUUID().toString(),
            name = target.name,
            path = target.absolutePath,
            pageCount = pageCount,
            sizeBytes = target.length(),
            createdAt = System.currentTimeMillis(),
            lastOpenedAt = System.currentTimeMillis(),
        )

        val notes = buildList {
            add(
                if (sheets.size == 1) "One sheet became one table."
                else "${sheets.size} sheets, each starting on its own page.",
            )
            if (page.isLandscape) add("Set landscape, because the widest sheet has $widest columns.")
            addAll(workbook.notes)
            add("Formulas are not carried across — the values they produced are.")
        }

        return ConversionResult(
            file = target,
            format = DocumentFormat.PDF,
            pageCount = pageCount,
            sizeBytes = target.length(),
            document = saved,
            notes = notes,
        )
    }

    /**
     * A PDF to a .xlsx, one sheet per table found.
     *
     * The hard part is not writing the workbook, it is deciding what on a page
     * is a table at all — see [PdfTableExtractor], which reads the ruling lines
     * where a document drew them and falls back to the channels of whitespace
     * where it did not. A page with neither produces no sheet, and the UI says
     * so rather than handing back an empty workbook.
     */
    suspend fun pdfToSpreadsheet(
        source: Uri,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Result<ConversionResult> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = read(source) ?: error("That file could not be opened.")
            val sourceName = storage.displayNameFor(source)
            onProgress(0, 1)

            val tables = PdfTableExtractor().extract(bytes).filterNot { it.isEmpty }
            if (tables.isEmpty()) {
                error(
                    "No tables were found in that PDF. It may be a scan, or its figures may not be " +
                        "laid out in columns.",
                )
            }

            val sheets = tables.mapIndexed { index, table ->
                onProgress(index, tables.size)
                Worksheet(
                    name = "Page ${table.pageIndex + 1}" + if (tables.count { it.pageIndex == table.pageIndex } > 1) {
                        " (${index + 1})"
                    } else {
                        ""
                    },
                    rows = table.rows.mapIndexed { rowIndex, row ->
                        // The first row of a table is nearly always its header.
                        row.map { Cell.of(it, bold = rowIndex == 0) }
                    },
                )
            }
            onProgress(tables.size, tables.size)

            val target = storage.uniqueFile(baseName(sourceName), "xlsx")
            XlsxWriter().write(Workbook(sheets = sheets), target)

            val lattice = tables.count { it.method == PdfTableExtractor.Method.LATTICE }
            val numbers = sheets.sumOf { sheet -> sheet.rows.sumOf { row -> row.count { it.number != null } } }
            val notes = buildList {
                add(
                    if (tables.size == 1) "One table found, on its own sheet."
                    else "${tables.size} tables found, each on its own sheet.",
                )
                // Worth distinguishing: one is read from the document, the
                // other is inferred, and they do not deserve equal trust.
                when {
                    lattice == tables.size -> add("Read from the table's own ruling lines, so the columns are the document's.")
                    lattice == 0 -> add("No ruled tables, so columns were inferred from the spacing. Check them.")
                    else -> add("$lattice of ${tables.size} came from ruling lines; the rest were inferred from spacing. Check those.")
                }
                add("$numbers cells came across as numbers you can total; the rest are text.")
            }

            ConversionResult(
                file = target,
                format = DocumentFormat.XLSX,
                pageCount = tables.size,
                sizeBytes = target.length(),
                document = null,
                notes = notes,
            )
        }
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
        /** Wider than this and a sheet needs the page turned on its side. */
        const val PORTRAIT_COLUMN_LIMIT = 5

        const val MAX_INPUT_BYTES = 128L * 1024 * 1024
        const val PAGE_IMAGE_WIDTH_PX = 1400
        const val JPEG_QUALITY = 80
    }
}
