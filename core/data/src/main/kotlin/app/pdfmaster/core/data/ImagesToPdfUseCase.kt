package app.pdfmaster.core.data

import android.content.Context
import android.net.Uri
import app.pdfmaster.core.model.ImagesToPdfOptions
import app.pdfmaster.core.model.PdfFile
import app.pdfmaster.core.pdf.ImagesPdfBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** A picture taken into JPG to PDF: a private copy, and how it stands. */
data class PickedImage(
    val id: String,
    val path: String,
    /** The name the picker showed, for the list and for "one PDF per picture". */
    val name: String,
    /** Width and height as the picture stands, EXIF orientation applied. */
    val width: Int,
    val height: Int,
    /** Clockwise quarter turns the user added. */
    val quarterTurns: Int = 0,
)

/** What a batch of picked files turned out to be. */
data class ImageImport(
    val accepted: List<PickedImage>,
    /** Names of files that could not be read as pictures. */
    val rejected: List<String>,
)

/** What a conversion wrote, and how many pictures went in as their own bytes. */
data class ImagesToPdfResult(val documents: List<PdfFile>, val keptOriginal: Int)

/**
 * JPG to PDF, the Android half: taking in what the picker handed over and
 * filing the result in the library. Laying out and writing pages is
 * [ImagesPdfBuilder]'s.
 *
 * Every picked file is copied into app storage once, read with the one-shot
 * grant the picker gave, and checked by decoding its header — a file named
 * .jpg that is really a text file, or a HEIC the device cannot decode, is
 * turned away at the door with its name rather than failing the whole
 * conversion later.
 */
class ImagesToPdfUseCase(
    private val context: Context,
    private val storage: FileStorage,
    private val documents: DocumentRepository,
    private val builder: ImagesPdfBuilder = ImagesPdfBuilder(),
) {

    suspend fun import(uris: List<Uri>): ImageImport = withContext(Dispatchers.IO) {
        val accepted = mutableListOf<PickedImage>()
        val rejected = mutableListOf<String>()
        for (uri in uris) {
            val name = storage.displayNameFor(uri) ?: "Picture"
            val copy = storage.importImage(uri)
            val size = copy?.let { ImagesPdfBuilder.shownSize(it.absolutePath) }
            if (copy == null || size == null) {
                copy?.delete()
                rejected += name
                continue
            }
            accepted += PickedImage(
                id = UUID.randomUUID().toString(),
                path = copy.absolutePath,
                name = name,
                width = size.first,
                height = size.second,
            )
        }
        ImageImport(accepted, rejected)
    }

    /**
     * Writes [images] as one PDF called [name], or one per picture named after
     * each, and puts the result in the library. The private copies are removed
     * once the documents exist; on failure they are kept, so trying again does
     * not mean picking everything again.
     */
    suspend fun convert(
        images: List<PickedImage>,
        options: ImagesToPdfOptions,
        name: String,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Result<ImagesToPdfResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(images.isNotEmpty()) { "Add at least one picture." }
            val groups = if (options.oneFilePerImage) {
                images.map { listOf(it) to it.name.substringBeforeLast('.').ifBlank { name } }
            } else {
                listOf(images to name)
            }

            var done = 0
            var kept = 0
            val written = mutableListOf<PdfFile>()
            try {
                for ((group, base) in groups) {
                    val target = storage.uniqueFile(base, "pdf")
                    val result = builder.build(
                        inputs = group.map { ImagesPdfBuilder.Input(it.path, it.quarterTurns) },
                        options = options,
                        outputFile = target,
                        onProgress = { page, _ -> onProgress(done + page, images.size) },
                    )
                    when (result) {
                        is ImagesPdfBuilder.Result.Failure -> {
                            val culprit = result.failedIndex?.let { group.getOrNull(it)?.name }
                            error(if (culprit != null) "$culprit could not be read." else result.message)
                        }
                        is ImagesPdfBuilder.Result.Success -> {
                            val document = PdfFile(
                                id = UUID.randomUUID().toString(),
                                name = result.file.name,
                                path = result.file.absolutePath,
                                pageCount = result.pageCount,
                                sizeBytes = result.file.length(),
                                createdAt = System.currentTimeMillis(),
                                lastOpenedAt = System.currentTimeMillis(),
                            )
                            documents.add(document)
                            written += document
                            kept += result.keptOriginal
                        }
                    }
                    done += group.size
                }
            } catch (t: Throwable) {
                // All or nothing: half of a "one PDF per picture" batch in the
                // library, with no way to tell which half, helps nobody.
                written.forEach { documents.delete(it.id) }
                throw t
            }
            discard(images)
            ImagesToPdfResult(written, kept)
        }
    }

    /** Removes the private copies of pictures that will not be converted. */
    fun discard(images: List<PickedImage>) {
        storage.deletePageFiles(images.map { it.path })
    }

    /** A default name for a new PDF of pictures: Images-2026-09-28. */
    fun suggestedName(): String = storage.suggestedDocumentName().replaceFirst("Scan-", "Images-")
}
