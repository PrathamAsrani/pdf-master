package app.pdfmaster.core.data

import android.net.Uri
import android.os.ParcelFileDescriptor
import app.pdfmaster.core.model.ImageResolution
import app.pdfmaster.core.pdf.PdfImageExporter
import app.pdfmaster.core.pdf.PdfImageExtractor
import app.pdfmaster.core.pdf.PdfPageRenderer
import app.pdfmaster.core.pdf.PdfUnlockResult
import app.pdfmaster.core.pdf.PdfUnlocker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A PDF opened for PDF to JPG. Holds a readable copy for the page renderer and
 * the list of pictures inside, both worked out once when it was opened.
 */
class PdfImageSource internal constructor(
    val name: String,
    val pageCount: Int,
    /** Pictures that can be taken out as they are. */
    val readableImages: Int,
    /** Pictures in formats this app cannot decode (JPEG 2000, JBIG2, fax). */
    val unreadableImages: Int,
    internal val file: File,
    internal val extractor: PdfImageExtractor,
    internal val images: List<PdfImageExtractor.ImageRef>,
)

sealed interface PdfImageOpen {
    class Opened(val source: PdfImageSource) : PdfImageOpen
    data object NeedsPassword : PdfImageOpen
    data object WrongPassword : PdfImageOpen

    /** Not a PDF at all — the bytes say so, whatever the name says. */
    data object NotPdf : PdfImageOpen

    /** Certificate security: nothing a password can open. */
    data object Unsupported : PdfImageOpen

    /** Damaged, empty, or gone before it could be read. */
    data object Failed : PdfImageOpen
}

/** Pictures written to a private folder, waiting to be saved or shared. */
data class ExportedImages(
    val files: List<File>,
    /** Pictures written as the file's own JPEG bytes. */
    val keptOriginal: Int = 0,
    /** Pictures that could not be read and were left out. */
    val skipped: Int = 0,
    /** Pages too large for the chosen dpi, drawn smaller. */
    val downscaled: Int = 0,
)

/**
 * PDF to JPG, the Android half: reading the file the picker handed over,
 * opening it if it is locked, and running [PdfImageExporter] into a private
 * folder. The pictures stay there — in the cache, cleared at the next launch —
 * until the user saves them somewhere of their choosing or shares them.
 */
class PdfToImagesUseCase(
    private val context: android.content.Context,
    private val storage: FileStorage,
    private val unlocker: PdfUnlocker = PdfUnlocker(),
    private val exporter: PdfImageExporter = PdfImageExporter(),
) {

    /**
     * Reads [uri] and gets it ready. Without a [password] an encrypted file
     * reports [PdfImageOpen.NeedsPassword] — unless it opens with the empty
     * password, as files locked only against printing or copying do.
     */
    suspend fun open(uri: Uri, password: String? = null): PdfImageOpen = withContext(Dispatchers.IO) {
        val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
            .getOrNull() ?: return@withContext PdfImageOpen.Failed
        if (!looksLikePdf(bytes)) return@withContext PdfImageOpen.NotPdf

        // One decrypted copy serves both the renderer, which cannot read an
        // encrypted file, and the extractor. The password is used here, once.
        val readable = when (val unlocked = unlocker.unlock(bytes, password ?: "")) {
            is PdfUnlockResult.Unlocked -> unlocked.bytes
            PdfUnlockResult.NotProtected -> bytes
            PdfUnlockResult.WrongPassword ->
                return@withContext if (password == null) PdfImageOpen.NeedsPassword else PdfImageOpen.WrongPassword
            PdfUnlockResult.Unsupported -> return@withContext PdfImageOpen.Unsupported
        }

        runCatching {
            val extractor = (PdfImageExtractor.open(readable) as? PdfImageExtractor.OpenResult.Opened)?.extractor
                ?: return@runCatching PdfImageOpen.Failed
            val dir = storage.imageExportDir
            val file = File(dir, "source-${System.currentTimeMillis()}.pdf").apply { writeBytes(readable) }
            // The platform renderer is the authority on how many pages can be
            // drawn: a file it refuses is damaged, whatever the parser thinks.
            val pageCount = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                android.graphics.pdf.PdfRenderer(descriptor).use { it.pageCount }
            }
            if (pageCount == 0) {
                file.delete()
                return@runCatching PdfImageOpen.Failed
            }
            val images = extractor.images()
            PdfImageOpen.Opened(
                PdfImageSource(
                    name = storage.displayNameFor(uri) ?: "Document.pdf",
                    pageCount = pageCount,
                    readableImages = images.count { it.readable },
                    unreadableImages = images.count { !it.readable },
                    file = file,
                    extractor = extractor,
                    images = images,
                ),
            )
        }.getOrElse { PdfImageOpen.Failed }
    }

    /** Draws [pages] (zero-based) of [source] as JPEGs at [resolution]. */
    suspend fun renderPages(
        source: PdfImageSource,
        pages: List<Int>,
        resolution: ImageResolution,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Result<ExportedImages> = withContext(Dispatchers.IO) {
        runCatching {
            require(pages.isNotEmpty()) { "Choose at least one page." }
            val descriptor = ParcelFileDescriptor.open(source.file, ParcelFileDescriptor.MODE_READ_ONLY)
            PdfPageRenderer(descriptor).use { renderer ->
                val report = exporter.renderPages(
                    renderer = renderer,
                    pages = pages,
                    dpi = resolution.dpi,
                    outDir = newOutputDir(),
                    baseName = PdfImageExporter.baseName(source.name),
                    onProgress = onProgress,
                )
                ExportedImages(files = report.files, downscaled = report.downscaled)
            }
        }
    }

    /** Takes every readable picture out of [source]. */
    suspend fun extractImages(
        source: PdfImageSource,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Result<ExportedImages> = withContext(Dispatchers.IO) {
        runCatching {
            val readable = source.images.filter { it.readable }
            require(readable.isNotEmpty()) { "This PDF has no pictures that can be taken out." }
            val report = exporter.extractPictures(
                extractor = source.extractor,
                images = readable,
                outDir = newOutputDir(),
                baseName = PdfImageExporter.baseName(source.name),
                onProgress = onProgress,
            )
            ExportedImages(
                files = report.files,
                keptOriginal = report.keptOriginal,
                skipped = report.skipped + source.unreadableImages,
            )
        }
    }

    /** Deletes the readable copy and every picture written from it. */
    fun close(source: PdfImageSource?) {
        source?.file?.delete()
        storage.clearImageExportCache()
    }

    private fun newOutputDir(): File =
        File(storage.imageExportDir, "out-${System.currentTimeMillis()}").apply { mkdirs() }

    companion object {
        /**
         * "%PDF-" within the first kilobyte. The header need not be at byte
         * zero — files with junk in front of it are common and every reader
         * accepts them — but a file without one is not a PDF.
         */
        fun looksLikePdf(bytes: ByteArray): Boolean {
            val window = String(bytes, 0, minOf(bytes.size, 1024), Charsets.ISO_8859_1)
            return window.contains("%PDF-")
        }
    }
}
