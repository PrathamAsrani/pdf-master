package app.pdfmaster.feature.scan

import kotlin.math.ceil
import kotlin.math.floor

/**
 * Arithmetic for the crop magnifier, apart from drawing so it is tested.
 *
 * The magnifier shows the photo around the corner being placed, enlarged, with
 * the corner always at its centre — that is what lets someone put it exactly
 * on the document's edge, which a fingertip covers.
 */
internal object LoupeMath {

    /**
     * Whether the magnifier goes in the top-right corner rather than the
     * top-left: always the half away from the corner being moved, so the
     * finger never sits on top of the view meant to show what is under it.
     */
    fun onRight(pointX: Float): Boolean = pointX < 0.5f

    /** The part of the photo to show, in bitmap pixels, and where it lands in the magnifier (0..1). */
    data class Window(
        val srcLeft: Int,
        val srcTop: Int,
        val srcWidth: Int,
        val srcHeight: Int,
        val dstLeft: Float,
        val dstTop: Float,
        val dstRight: Float,
        val dstBottom: Float,
    ) {
        val isEmpty: Boolean get() = srcWidth <= 0 || srcHeight <= 0
    }

    /**
     * A square of side `2 * halfSpan` bitmap pixels centred on ([cx], [cy]),
     * clipped to the bitmap. The clipped part's place inside the full square
     * is returned as fractions, so a corner on the very edge of the photo
     * still sits on the crosshair with dark beyond it, instead of the view
     * sliding inwards and putting the corner somewhere else.
     */
    fun window(cx: Float, cy: Float, halfSpan: Float, bitmapWidth: Int, bitmapHeight: Int): Window {
        val span = 2 * halfSpan
        val left = cx - halfSpan
        val top = cy - halfSpan
        val l = floor(left.coerceIn(0f, bitmapWidth.toFloat())).toInt()
        val t = floor(top.coerceIn(0f, bitmapHeight.toFloat())).toInt()
        val r = ceil((left + span).coerceIn(0f, bitmapWidth.toFloat())).toInt()
        val b = ceil((top + span).coerceIn(0f, bitmapHeight.toFloat())).toInt()
        return Window(
            srcLeft = l,
            srcTop = t,
            srcWidth = r - l,
            srcHeight = b - t,
            dstLeft = ((l - left) / span).coerceIn(0f, 1f),
            dstTop = ((t - top) / span).coerceIn(0f, 1f),
            dstRight = ((r - left) / span).coerceIn(0f, 1f),
            dstBottom = ((b - top) / span).coerceIn(0f, 1f),
        )
    }

    /**
     * How many bitmap pixels either side of the corner to show: the
     * magnifier's radius on screen, divided by the magnification, converted
     * from screen pixels to bitmap pixels.
     */
    fun halfSpan(loupeRadiusPx: Float, magnification: Float, bitmapPxPerScreenPx: Float): Float =
        loupeRadiusPx / magnification * bitmapPxPerScreenPx
}
