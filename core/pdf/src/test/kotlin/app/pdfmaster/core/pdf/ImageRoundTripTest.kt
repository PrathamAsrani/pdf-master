package app.pdfmaster.core.pdf

import app.pdfmaster.core.pdf.PdfImageExtractor.ExtractedImage
import app.pdfmaster.core.pdf.PdfImageExtractor.OpenResult
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JPG to PDF and back again should hand back the photo that went in — the
 * same bytes, not a lookalike. This is the promise both tools make, checked
 * end to end with the writer one uses and the extractor the other uses.
 */
class ImageRoundTripTest {

    private fun write(pages: Int, block: (JpegPdfWriter) -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        JpegPdfWriter(out, pages).apply {
            writeHeader()
            block(this)
            finish()
        }
        return out.toByteArray()
    }

    @Test
    fun `photos written into a PDF come back out byte for byte, in order`() {
        val photos = listOf(TestImages.jpeg(64, 48), TestImages.jpeg(30, 90, gray = true), TestImages.jpeg(50, 50, progressive = true))
        val pdf = write(photos.size) { writer ->
            photos.forEachIndexed { i, jpeg ->
                val info = requireNotNull(JpegInfo.read(jpeg))
                writer.writePage(
                    widthPt = 595, heightPt = 842, jpeg = jpeg,
                    jpegWidth = info.width, jpegHeight = info.height,
                    imageRect = PointRect(0f, 0f, 595f, 842f),
                    color = if (info.components == 1) JpegColor.GRAY else JpegColor.RGB,
                    quarterTurns = i,
                )
            }
        }

        val extractor = (PdfImageExtractor.open(pdf) as OpenResult.Opened).extractor
        val images = extractor.images()
        assertEquals(3, extractor.pageCount)
        assertEquals(listOf(0, 1, 2), images.map { it.pageIndex })
        images.forEachIndexed { i, ref ->
            assertArrayEquals("photo $i", photos[i], (extractor.read(ref) as ExtractedImage.Jpeg).bytes)
        }
    }

    @Test
    fun `a gray photo is declared gray, not RGB`() {
        val jpeg = TestImages.jpeg(20, 20, gray = true)
        val text = String(write(1) {
            it.writePage(100, 100, jpeg, 20, 20, PointRect(0f, 0f, 100f, 100f), JpegColor.GRAY)
        }, Charsets.ISO_8859_1)
        assertTrue(text.contains("/ColorSpace /DeviceGray"))
    }

    /**
     * Each quarter turn must map the image's corners to the right corners of
     * the box. Checked by pushing the unit square's corners through the matrix
     * the writer emitted.
     */
    @Test
    fun `quarter turns land each corner of the picture on the right corner of its box`() {
        // Box: 100..300 across, and on an 800pt page 100..500 down from the top,
        // so 300..700 up from the bottom in PDF space.
        val rect = PointRect(100f, 100f, 300f, 500f)
        fun matrix(turns: Int): List<Float> {
            val text = String(write(1) {
                it.writePage(400, 800, ByteArray(4), 10, 10, rect, quarterTurns = turns)
            }, Charsets.ISO_8859_1)
            return Regex("""q\n(.+) cm\n""").find(text)!!.groupValues[1].split(" ").map { it.toFloat() }
        }
        fun apply(m: List<Float>, u: Float, v: Float) = (m[0] * u + m[2] * v + m[4]) to (m[1] * u + m[3] * v + m[5])

        // The image's top-left corner is u=0, v=1.
        val topLeft = 0f to 1f
        val expectations = mapOf(
            0 to (100f to 700f), // unturned: top-left stays top-left
            1 to (300f to 700f), // a clockwise turn carries it to the top right
            2 to (300f to 300f), // half a turn: bottom right
            3 to (100f to 300f), // three turns: bottom left
        )
        for ((turns, corner) in expectations) {
            val m = matrix(turns)
            assertEquals("turns=$turns", corner, apply(m, topLeft.first, topLeft.second))
            // Whatever the turn, the picture fills exactly the box.
            val corners = listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f).map { apply(m, it.first, it.second) }
            assertEquals("turns=$turns x", 100f to 300f, corners.minOf { it.first } to corners.maxOf { it.first })
            assertEquals("turns=$turns y", 300f to 700f, corners.minOf { it.second } to corners.maxOf { it.second })
        }
    }
}
