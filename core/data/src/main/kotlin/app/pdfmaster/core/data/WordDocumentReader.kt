package app.pdfmaster.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import app.pdfmaster.core.model.DocumentFormat
import app.pdfmaster.core.model.RichDocument
import app.pdfmaster.core.office.DocReader
import app.pdfmaster.core.office.DocxReader
import app.pdfmaster.core.office.OfficeFormatException
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A Word file opened for reading, with everything the viewer needs to draw it. */
data class OpenedWordDocument(
    val name: String,
    val format: DocumentFormat,
    val sizeBytes: Long,
    val document: RichDocument,
    /**
     * The document's images, decoded, in the same order as
     * [RichDocument.images]. An entry is null when the bytes turned out not to
     * be an image this device can decode, which the viewer shows as a gap rather
     * than pretending the picture was not there.
     */
    val bitmaps: List<Bitmap?>,
)

/**
 * Opens a .docx or .doc for reading inside the app.
 *
 * This exists because the app converts PDFs into Word documents and then had no
 * way to show one. Handing the result to another app to be viewed is the one
 * thing this app does not do — there may be no such app installed, and a
 * document that has to leave to be read contradicts the whole premise.
 *
 * It reuses the converter's readers rather than a second parser. The same
 * [DocxReader] that feeds the PDF writer feeds the viewer, so what the viewer
 * shows is exactly what a conversion would carry: if a rule or a colour is
 * missing on screen, it is missing from the file, which makes this screen a
 * check on the converter as well as a feature.
 */
class WordDocumentReader(
    private val context: Context,
    private val storage: FileStorage,
) {

    /**
     * [source] is either a path to a file in this app's storage or a content URI
     * from the system picker. One parameter rather than two: a navigation route
     * carries strings, and the caller should not have to model the difference.
     */
    suspend fun open(source: String): Result<OpenedWordDocument> = withContext(Dispatchers.IO) {
        runCatching {
            val (bytes, name) = read(source)
            if (bytes.isEmpty()) error("That file is empty.")

            val format = DocumentFormat.sniff(bytes.copyOf(minOf(16, bytes.size)), name)
            val document = when (format) {
                DocumentFormat.DOCX -> DocxReader().read(bytes.inputStream())
                DocumentFormat.DOC -> DocReader().read(bytes)
                DocumentFormat.PDF -> error("That is a PDF. Open it in the reader instead.")
                null -> error("That is not a Word document.")
            }
            if (document.isEmpty) error("That document has no text in it.")

            OpenedWordDocument(
                name = name ?: "Document",
                format = format,
                sizeBytes = bytes.size.toLong(),
                document = document,
                bitmaps = document.images.map { decode(it.bytes) },
            )
        }.recoverCatching { error ->
            throw when (error) {
                is OfficeFormatException -> error
                is OutOfMemoryError -> IllegalStateException("That document is too large to open.")
                else -> error
            }
        }
    }

    private fun read(source: String): Pair<ByteArray, String?> {
        if (!source.contains("://")) {
            val file = File(source)
            if (!file.isFile) error("That file is no longer on this device.")
            if (file.length() > MAX_INPUT_BYTES) error("That document is too large to open.")
            return file.readBytes() to file.name
        }
        val uri = Uri.parse(source)
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_INPUT_BYTES) error("That document is too large to open.")
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        } ?: error("That file could not be opened.")
        return bytes to storage.displayNameFor(uri)
    }

    /**
     * Decoded at a bounded size. A scanned page inside a .docx is routinely
     * 2000px wide and there can be one per page; decoding them at full size is
     * how a viewer runs out of memory on the document it was asked to show.
     */
    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > MAX_IMAGE_WIDTH_PX) sample *= 2
        return runCatching {
            BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample },
            )
        }.getOrNull()
    }

    private companion object {
        const val MAX_INPUT_BYTES = 64L * 1024 * 1024
        const val MAX_IMAGE_WIDTH_PX = 1400
    }
}
