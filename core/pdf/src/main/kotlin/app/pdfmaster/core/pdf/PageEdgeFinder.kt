package app.pdfmaster.core.pdf

import android.graphics.Bitmap
import app.pdfmaster.core.model.CropQuad
import app.pdfmaster.core.model.ScanPage

/**
 * [DocumentEdgeDetector] for a scan page on disk: decodes it small, the way it
 * stands (EXIF and the page's own turns applied, so the corners land in the
 * same space the crop editor and the warp use), and reads its brightness.
 * Off the main thread only.
 */
class PageEdgeFinder(private val warper: ImageWarper = ImageWarper()) {

    fun find(page: ScanPage): CropQuad? {
        val bitmap = warper.decodeUpright(page.imagePath, page.rotationDegrees, ANALYSIS_EDGE_PX) ?: return null
        return try {
            DocumentEdgeDetector.detect(luma(bitmap), bitmap.width, bitmap.height)
        } finally {
            bitmap.recycle()
        }
    }

    private fun luma(bitmap: Bitmap): IntArray {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        for (i in pixels.indices) {
            val c = pixels[i]
            pixels[i] = ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
        }
        return pixels
    }

    private companion object {
        /** Big enough for corners to within a percent, small enough to take a few milliseconds. */
        const val ANALYSIS_EDGE_PX = 320
    }
}
