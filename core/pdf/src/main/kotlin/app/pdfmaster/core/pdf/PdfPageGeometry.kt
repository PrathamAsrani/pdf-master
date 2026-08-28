package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.PageSize
import kotlin.math.roundToInt

/** A rectangle in PDF points. */
data class PointRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

data class PageGeometry(val widthPt: Int, val heightPt: Int, val imageRect: PointRect)

/**
 * Pure geometry, deliberately free of Android types so it can be unit-tested on
 * the JVM. Everything the exporter puts on a page is decided here — and the only
 * thing it can decide is where the image goes.
 */
object PdfPageGeometry {

    /** A4 long edge, used to size an "Original" page sensibly. */
    private const val ORIGINAL_LONG_EDGE_PT = 842f

    fun geometryFor(pageSize: PageSize, imageWidthPx: Int, imageHeightPx: Int): PageGeometry {
        val imgW = imageWidthPx.coerceAtLeast(1).toFloat()
        val imgH = imageHeightPx.coerceAtLeast(1).toFloat()
        val landscape = imgW > imgH

        if (pageSize.isOriginal) {
            // The page takes the shape of the photo, scaled so its long edge
            // matches an A4 long edge. No bars, no crop.
            val scale = ORIGINAL_LONG_EDGE_PT / maxOf(imgW, imgH)
            val w = (imgW * scale).roundToInt().coerceAtLeast(1)
            val h = (imgH * scale).roundToInt().coerceAtLeast(1)
            return PageGeometry(w, h, PointRect(0f, 0f, w.toFloat(), h.toFloat()))
        }

        // Fixed stock: the sheet turns to match the photo so a landscape shot is
        // not shrunk into a portrait letterbox.
        val pageW = if (landscape) pageSize.heightPt else pageSize.widthPt
        val pageH = if (landscape) pageSize.widthPt else pageSize.heightPt

        val scale = minOf(pageW / imgW, pageH / imgH)
        val drawW = imgW * scale
        val drawH = imgH * scale
        val left = (pageW - drawW) / 2f
        val top = (pageH - drawH) / 2f

        return PageGeometry(
            widthPt = pageW,
            heightPt = pageH,
            imageRect = PointRect(left, top, left + drawW, top + drawH),
        )
    }
}
