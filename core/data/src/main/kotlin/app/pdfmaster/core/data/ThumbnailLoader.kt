package app.pdfmaster.core.data

import android.graphics.Bitmap
import android.util.LruCache
import app.pdfmaster.core.model.ScanPage
import app.pdfmaster.core.pdf.ImageWarper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Small, bounded bitmap cache for grid thumbnails. A page tile is ~130dp wide,
 * so nothing here decodes anywhere near a full photo — the cache is capped at an
 * eighth of the heap and evicts by byte count.
 */
class ThumbnailLoader(private val warper: ImageWarper = ImageWarper()) {

    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8).coerceAtMost(48L * 1024 * 1024).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** Thumbnail of a page as it will look after its crop and rotation. */
    suspend fun thumbnail(page: ScanPage, maxEdgePx: Int): Bitmap? {
        val key = "${page.imagePath}|${page.rotationDegrees}|${page.quad.hashCode()}|$maxEdgePx"
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            warper.renderPage(page, maxEdgePx)?.also { cache.put(key, it) }
        }
    }

    /**
     * The whole frame, turned the way the user has turned it but *not* cropped —
     * what the crop editor draws its handles on. Rotation is part of the key, so
     * hitting ROTATE loads the turned image instead of the cached original.
     */
    suspend fun sourceImage(page: ScanPage, maxEdgePx: Int): Bitmap? {
        val key = "raw|${page.imagePath}|${page.rotationDegrees}|$maxEdgePx"
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            warper.decodeUpright(page.imagePath, page.rotationDegrees, maxEdgePx)
                ?.also { cache.put(key, it) }
        }
    }

    fun evict(page: ScanPage) {
        cache.snapshot().keys
            .filter { it.startsWith(page.imagePath) || it.startsWith("raw|${page.imagePath}") }
            .forEach { cache.remove(it) }
    }

    fun clear() = cache.evictAll()
}
