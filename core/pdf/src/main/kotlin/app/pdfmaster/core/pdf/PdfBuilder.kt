package app.pdfmaster.core.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import app.pdfmaster.core.model.ExportOptions
import app.pdfmaster.core.model.ScanPage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * The only thing this interface can do is put an image on a page.
 *
 * That is the point. Page numbers are ordering guides in the Arrange screen and
 * must never be written into the exported file, so the exporter is given a
 * surface with no way to draw text at all — the guarantee is structural, not a
 * rule someone has to remember. `PageSurfaceContractTest` asserts the shape of
 * this interface; if you add a text method there, you have broken the promise on the
 * store listing.
 */
internal interface PageSurface {
    fun drawPageImage(bitmap: Bitmap, destination: RectF)
}

private class CanvasPageSurface(private val canvas: Canvas) : PageSurface {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    override fun drawPageImage(bitmap: Bitmap, destination: RectF) {
        canvas.drawBitmap(bitmap, Rect(0, 0, bitmap.width, bitmap.height), destination, paint)
    }
}

sealed interface BuildResult {
    data class Success(val file: File, val pageCount: Int, val sizeBytes: Long) : BuildResult
    data class Failure(val message: String) : BuildResult
}

/**
 * Assembles pages into a PDF with the platform's own writer. No third-party PDF
 * library, no network, no temporary copy outside app storage.
 */
class PdfBuilder(private val warper: ImageWarper = ImageWarper()) {

    /**
     * @param onProgress called with (completedPages, totalPages) as each page lands.
     */
    fun build(
        pages: List<ScanPage>,
        options: ExportOptions,
        outputFile: File,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): BuildResult {
        if (pages.isEmpty()) return BuildResult.Failure("There are no pages to export.")

        val document = PdfDocument()
        try {
            pages.forEachIndexed { index, page ->
                val bitmap = warper.renderPage(page, options.quality.maxEdgePx)
                    ?: return BuildResult.Failure("Page ${index + 1} could not be read.")
                val compressed = recompress(bitmap, options.quality.jpegQuality)
                if (compressed !== bitmap) bitmap.recycle()

                val geometry = PdfPageGeometry.geometryFor(
                    pageSize = options.pageSize,
                    imageWidthPx = compressed.width,
                    imageHeightPx = compressed.height,
                )

                val pageInfo = PdfDocument.PageInfo.Builder(
                    geometry.widthPt,
                    geometry.heightPt,
                    index + 1,
                ).create()

                val pdfPage = document.startPage(pageInfo)
                val surface: PageSurface = CanvasPageSurface(pdfPage.canvas)
                surface.drawPageImage(
                    compressed,
                    RectF(
                        geometry.imageRect.left,
                        geometry.imageRect.top,
                        geometry.imageRect.right,
                        geometry.imageRect.bottom,
                    ),
                )
                document.finishPage(pdfPage)
                compressed.recycle()
                onProgress(index + 1, pages.size)
            }

            outputFile.parentFile?.mkdirs()
            FileOutputStream(outputFile).use { document.writeTo(it) }
            return BuildResult.Success(outputFile, pages.size, outputFile.length())
        } catch (t: Throwable) {
            runCatching { outputFile.delete() }
            return BuildResult.Failure(t.message ?: "The PDF could not be written.")
        } finally {
            document.close()
        }
    }

    /**
     * Round-trips the bitmap through JPEG so the quality setting actually shrinks
     * the file rather than only changing the pixel count.
     */
    private fun recompress(bitmap: Bitmap, quality: Int): Bitmap {
        if (quality >= 100) return bitmap
        val bytes = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            out.toByteArray()
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: bitmap
    }
}
