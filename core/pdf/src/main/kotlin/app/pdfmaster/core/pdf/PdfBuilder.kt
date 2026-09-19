package app.pdfmaster.core.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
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

/**
 * Encodes the page bitmap as a JPEG and hands the bytes to [JpegPdfWriter], which
 * embeds them whole. The photo keeps the compression it was taken with instead of
 * being stored as raw pixels.
 */
private class JpegPageSurface(
    private val writer: JpegPdfWriter,
    private val widthPt: Int,
    private val heightPt: Int,
    private val jpegQuality: Int,
) : PageSurface {

    override fun drawPageImage(bitmap: Bitmap, destination: RectF) {
        val opaque = flattenOntoWhite(bitmap)
        val jpeg = ByteArrayOutputStream(INITIAL_BUFFER_BYTES).use { out ->
            opaque.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)
            out.toByteArray()
        }
        val width = opaque.width
        val height = opaque.height
        if (opaque !== bitmap) opaque.recycle()

        writer.writePage(
            widthPt = widthPt,
            heightPt = heightPt,
            jpeg = jpeg,
            jpegWidth = width,
            jpegHeight = height,
            imageRect = PointRect(
                destination.left,
                destination.top,
                destination.right,
                destination.bottom,
            ),
        )
    }

    /**
     * JPEG has no alpha channel, and anything transparent encodes as black. A
     * photo is opaque already, but a PNG picked from the gallery need not be, so
     * a page with alpha is laid on white first — the colour a page would be.
     */
    private fun flattenOntoWhite(bitmap: Bitmap): Bitmap {
        if (!bitmap.hasAlpha()) return bitmap
        val flattened = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        Canvas(flattened).apply {
            drawColor(Color.WHITE)
            drawBitmap(bitmap, 0f, 0f, null)
        }
        return flattened
    }

    private companion object {
        const val INITIAL_BUFFER_BYTES = 512 * 1024
    }
}

sealed interface BuildResult {
    data class Success(val file: File, val pageCount: Int, val sizeBytes: Long) : BuildResult
    data class Failure(val message: String) : BuildResult
}

/**
 * Assembles pages into a PDF. No third-party PDF library, no network, no
 * temporary copy outside app storage.
 *
 * The file is written by [JpegPdfWriter] rather than by the platform's
 * `PdfDocument`, because `PdfDocument` can only be handed decoded pixels and
 * stores them losslessly — a scan came out around ten times bigger than the
 * photograph it was made from, at every quality setting, since the quality
 * setting only ever degraded the pixels on their way in. Embedding the JPEG
 * gives the same page back at the size the compression actually implies.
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

        outputFile.parentFile?.mkdirs()
        try {
            FileOutputStream(outputFile).use { stream ->
                val writer = JpegPdfWriter(stream, pages.size)
                writer.writeHeader()

                pages.forEachIndexed { index, page ->
                    // Thrown, not returned: the file on disk is half a PDF at this
                    // point, and the catch below is what deletes it.
                    val bitmap = warper.renderPage(page, options.quality.maxEdgePx)
                        ?: throw PageReadException(index + 1)

                    val geometry = PdfPageGeometry.geometryFor(
                        pageSize = options.pageSize,
                        imageWidthPx = bitmap.width,
                        imageHeightPx = bitmap.height,
                    )

                    val surface: PageSurface = JpegPageSurface(
                        writer = writer,
                        widthPt = geometry.widthPt,
                        heightPt = geometry.heightPt,
                        jpegQuality = options.quality.jpegQuality,
                    )
                    surface.drawPageImage(
                        bitmap,
                        RectF(
                            geometry.imageRect.left,
                            geometry.imageRect.top,
                            geometry.imageRect.right,
                            geometry.imageRect.bottom,
                        ),
                    )
                    bitmap.recycle()
                    onProgress(index + 1, pages.size)
                }

                writer.finish()
            }
            return BuildResult.Success(outputFile, pages.size, outputFile.length())
        } catch (t: Throwable) {
            runCatching { outputFile.delete() }
            return BuildResult.Failure(t.message ?: "The PDF could not be written.")
        }
    }
}

private class PageReadException(pageNumber: Int) :
    RuntimeException("Page $pageNumber could not be read.")
