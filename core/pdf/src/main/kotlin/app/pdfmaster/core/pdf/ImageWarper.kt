package app.pdfmaster.core.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import app.pdfmaster.core.model.CropQuad
import app.pdfmaster.core.model.ScanPage
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Turns a captured or picked image into the bitmap that goes on the page:
 * decoded at a bounded size, turned upright, rotated by the user's quarter-turns
 * and warped so the four corners they dragged become the four corners of a
 * rectangle.
 *
 * Everything here is CPU-bound and must be called off the main thread.
 */
class ImageWarper {

    /** Decode with a power-of-two subsample so a 12MP photo never lands whole in memory. */
    fun decode(path: String, maxEdgePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val longest = max(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longest / (sample * 2) >= maxEdgePx) sample *= 2

        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(path, options) ?: return null
        val upright = applyExifRotation(decoded, path)
        return clampToMaxEdge(upright, maxEdgePx)
    }

    /**
     * Decode and apply the user's quarter-turns, with no crop. This is what the
     * crop editor works on: the whole frame, the way up the user put it.
     */
    fun decodeUpright(path: String, rotationDegrees: Int, maxEdgePx: Int): Bitmap? {
        val decoded = decode(path, maxEdgePx) ?: return null
        if (rotationDegrees % 360 == 0) return decoded
        val rotated = rotate(decoded, rotationDegrees)
        if (rotated !== decoded && !decoded.isRecycled) decoded.recycle()
        return rotated
    }

    /**
     * The full page pipeline: decode, rotate by the page's quarter-turns, then
     * warp the crop quad onto a rectangle. A page whose quad is untouched and
     * which was never rotated skips the warp entirely.
     */
    fun renderPage(page: ScanPage, maxEdgePx: Int): Bitmap? {
        val decoded = decode(page.imagePath, maxEdgePx) ?: return null
        val rotated = if (page.rotationDegrees % 360 == 0) decoded else rotate(decoded, page.rotationDegrees)
        if (rotated !== decoded && !decoded.isRecycled) decoded.recycle()
        if (page.quad.isFull) return rotated
        val warped = warp(rotated, page.quad)
        if (warped !== rotated && !rotated.isRecycled) rotated.recycle()
        return warped
    }

    /**
     * Maps the quad onto a rectangle whose size is the average of the opposite
     * edge lengths, so a photo taken at an angle comes out square-on without
     * stretching one side.
     */
    fun warp(source: Bitmap, quad: CropQuad): Bitmap {
        val w = source.width.toFloat()
        val h = source.height.toFloat()
        val pts = quad.points.map { floatArrayOf(it.x * w, it.y * h) }
        val (tl, tr) = pts[0] to pts[1]
        val (br, bl) = pts[2] to pts[3]

        val topEdge = distance(tl, tr)
        val bottomEdge = distance(bl, br)
        val leftEdge = distance(tl, bl)
        val rightEdge = distance(tr, br)

        val outW = ((topEdge + bottomEdge) / 2f).roundToInt().coerceAtLeast(1)
        val outH = ((leftEdge + rightEdge) / 2f).roundToInt().coerceAtLeast(1)

        val src = floatArrayOf(
            tl[0], tl[1],
            tr[0], tr[1],
            br[0], br[1],
            bl[0], bl[1],
        )
        val dst = floatArrayOf(
            0f, 0f,
            outW.toFloat(), 0f,
            outW.toFloat(), outH.toFloat(),
            0f, outH.toFloat(),
        )

        val matrix = Matrix()
        if (!matrix.setPolyToPoly(src, 0, dst, 0, 4)) return source

        val output = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        Canvas(output).apply {
            drawColor(android.graphics.Color.WHITE)
            drawBitmap(source, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }
        return output
    }

    fun rotate(source: Bitmap, degrees: Int): Bitmap {
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    private fun clampToMaxEdge(bitmap: Bitmap, maxEdgePx: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxEdgePx) return bitmap
        val scale = maxEdgePx.toFloat() / longest
        val scaled = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).roundToInt().coerceAtLeast(1),
            (bitmap.height * scale).roundToInt().coerceAtLeast(1),
            true,
        )
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    private fun applyExifRotation(bitmap: Bitmap, path: String): Bitmap {
        if (!File(path).exists()) return bitmap
        val degrees = runCatching {
            when (ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        }.getOrDefault(0)
        if (degrees == 0) return bitmap
        val rotated = rotate(bitmap, degrees)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    private fun distance(a: FloatArray, b: FloatArray): Float {
        val dx = a[0] - b[0]
        val dy = a[1] - b[1]
        return sqrt(dx * dx + dy * dy)
    }
}
