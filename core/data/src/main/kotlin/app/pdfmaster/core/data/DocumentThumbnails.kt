package app.pdfmaster.core.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import app.pdfmaster.core.model.PdfFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The first page of a document, small.
 *
 * A file list that shows a grey rectangle where the document should be is the
 * clearest sign of an unfinished app: everything else can be right and the
 * library still looks like a placeholder. Rendering page one costs real work,
 * so it is done once and kept — in memory while the app runs, and on disk
 * afterwards, so the list is instant on the second launch.
 *
 * Nothing here ever throws at the caller. A document that cannot be rendered —
 * a file since deleted, or one still locked behind a password, which the
 * platform renderer refuses outright — simply has no thumbnail, and the list
 * keeps the plain mark in its place. That is a normal outcome, not an error.
 */
class DocumentThumbnails(
    private val storage: FileStorage,
    private val documents: DocumentRepository,
) {

    private val memory = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 16).coerceAtMost(16L * 1024 * 1024).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    // One render at a time. A list that scrolls fast would otherwise open a
    // renderer per row and spend the whole device on documents nobody has
    // looked at yet.
    private val rendering = Mutex()

    suspend fun thumbnail(document: PdfFile, widthPx: Int): Bitmap? {
        val key = key(document, widthPx)
        memory.get(key)?.let { return it }

        return withContext(Dispatchers.IO) {
            val cached = File(storage.thumbnailsDir, "$key.png")
            if (cached.exists()) {
                decode(cached)?.also { memory.put(key, it) }
            } else {
                rendering.withLock {
                    // Another row may have rendered it while this one waited.
                    memory.get(key) ?: render(document, widthPx)?.also { bitmap ->
                        memory.put(key, bitmap)
                        write(bitmap, cached)
                    }
                }
            }
        }
    }

    private suspend fun render(document: PdfFile, widthPx: Int): Bitmap? {
        val opened = documents.openRenderer(document) as? PdfOpenResult.Opened ?: return null
        return opened.renderer.use { renderer ->
            runCatching { renderer.renderPage(0, widthPx) }.getOrNull()
        }
    }

    private fun decode(file: File): Bitmap? =
        runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()

    private fun write(bitmap: Bitmap, file: File) {
        runCatching {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.onFailure { runCatching { file.delete() } }
    }

    /**
     * Keyed by what the picture is of, not merely by which document it belongs
     * to: editing a file and saving it over itself must not keep showing the
     * page as it was before.
     */
    private fun key(document: PdfFile, widthPx: Int): String {
        val stamp = document.path?.let { File(it).lastModified() } ?: document.createdAt
        return "${document.id}_${stamp}_$widthPx"
    }

    /** Drops a document's pictures, for when it is deleted or renamed away. */
    fun forget(documentId: String) {
        runCatching {
            storage.thumbnailsDir.listFiles()
                ?.filter { it.name.startsWith("${documentId}_") }
                ?.forEach { it.delete() }
        }
        memory.evictAll()
    }
}
