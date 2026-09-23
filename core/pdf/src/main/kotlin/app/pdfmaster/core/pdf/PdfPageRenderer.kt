package app.pdfmaster.core.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.Closeable
import kotlin.math.roundToInt

/**
 * Reads a PDF with the platform renderer. `PdfRenderer` allows exactly one open
 * page at a time, so every access is serialised on this object's monitor —
 * a reader that flings through pages will otherwise crash the process.
 *
 * Close it when the reader leaves the screen; the descriptor is held open until
 * then so page turns stay instant.
 */
class PdfPageRenderer(descriptor: ParcelFileDescriptor) : Closeable {

    private val fileDescriptor = descriptor
    private val renderer = PdfRenderer(descriptor)
    private var closed = false

    val pageCount: Int get() = synchronized(this) { if (closed) 0 else renderer.pageCount }

    /** Aspect ratio (width / height) of a page, for sizing the page card before it renders. */
    fun aspectRatio(index: Int): Float = synchronized(this) {
        if (closed) return 0.707f
        renderer.openPage(index.coerceIn(0, renderer.pageCount - 1)).use { page ->
            if (page.height == 0) 0.707f else page.width.toFloat() / page.height.toFloat()
        }
    }

    /**
     * A page's size in PDF points, which is the space edits are stored in.
     * `PdfRenderer` reports pages at 72 dpi, so a point is a pixel here.
     */
    fun sizePt(index: Int): Pair<Float, Float> = synchronized(this) {
        if (closed) return 595f to 842f
        renderer.openPage(index.coerceIn(0, renderer.pageCount - 1)).use { page ->
            page.width.toFloat() to page.height.toFloat()
        }
    }

    /**
     * Renders one page to a bitmap [targetWidthPx] wide, on white — a PDF page
     * with transparency would otherwise show the dark reader field through it.
     */
    fun renderPage(index: Int, targetWidthPx: Int): Bitmap? = synchronized(this) {
        if (closed) return null
        val count = renderer.pageCount
        if (count == 0 || index !in 0 until count) return null

        renderer.openPage(index).use { page ->
            val width = targetWidthPx.coerceAtLeast(1)
            val height = if (page.width == 0) {
                width
            } else {
                (width * page.height.toFloat() / page.width.toFloat()).roundToInt().coerceAtLeast(1)
            }
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap
        }
    }

    override fun close() = synchronized(this) {
        if (closed) return
        closed = true
        runCatching { renderer.close() }
        runCatching { fileDescriptor.close() }
        Unit
    }
}
