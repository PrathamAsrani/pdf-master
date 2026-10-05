package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.ImageOrientation
import app.pdfmaster.core.model.ImagePageSize
import app.pdfmaster.core.model.ImagesToPdfOptions
import app.pdfmaster.core.model.PageSize
import kotlin.math.roundToInt

/**
 * Where a picture goes on its page, for JPG to PDF. Pure geometry so the rules
 * are tested on the JVM.
 *
 * The picture is always *contained*: scaled until it touches the margin on one
 * axis, centred on the other, never cropped and never stretched. A small image
 * is scaled up to fill the sheet, which is what every converter in the field
 * does and what someone putting a receipt on an A4 page expects.
 */
object ImagePageLayout {

    /** A "Fit" page's long edge: the long edge of A4, so pages sit well beside A4 ones. */
    private const val FIT_LONG_EDGE_PT = 842f

    fun layout(imageWidthPx: Int, imageHeightPx: Int, options: ImagesToPdfOptions): PageGeometry {
        val imgW = imageWidthPx.coerceAtLeast(1).toFloat()
        val imgH = imageHeightPx.coerceAtLeast(1).toFloat()
        val margin = options.margin.points.toFloat()

        if (options.pageSize == ImagePageSize.FIT) {
            // The picture's own shape, with the margin as a frame around it, and
            // the whole page no bigger along its long edge than A4.
            val scale = (FIT_LONG_EDGE_PT - 2 * margin) / maxOf(imgW, imgH)
            val drawW = imgW * scale
            val drawH = imgH * scale
            val pageW = (drawW + 2 * margin).roundToInt().coerceAtLeast(1)
            val pageH = (drawH + 2 * margin).roundToInt().coerceAtLeast(1)
            return centred(pageW, pageH, drawW, drawH)
        }

        val stock = if (options.pageSize == ImagePageSize.A4) PageSize.A4 else PageSize.LETTER
        val landscape = when (options.orientation) {
            ImageOrientation.PORTRAIT -> false
            ImageOrientation.LANDSCAPE -> true
            ImageOrientation.AUTO -> imgW > imgH
        }
        val pageW = if (landscape) stock.heightPt else stock.widthPt
        val pageH = if (landscape) stock.widthPt else stock.heightPt

        val scale = minOf((pageW - 2 * margin) / imgW, (pageH - 2 * margin) / imgH)
        return centred(pageW, pageH, imgW * scale, imgH * scale)
    }

    private fun centred(pageW: Int, pageH: Int, drawW: Float, drawH: Float): PageGeometry {
        val left = (pageW - drawW) / 2f
        val top = (pageH - drawH) / 2f
        return PageGeometry(pageW, pageH, PointRect(left, top, left + drawW, top + drawH))
    }
}
