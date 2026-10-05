package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.ImageMargin
import app.pdfmaster.core.model.ImageOrientation
import app.pdfmaster.core.model.ImagePageSize
import app.pdfmaster.core.model.ImagesToPdfOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Page size, orientation and margin for JPG to PDF. */
class ImagePageLayoutTest {

    private fun layout(w: Int, h: Int, size: ImagePageSize, orientation: ImageOrientation = ImageOrientation.AUTO, margin: ImageMargin = ImageMargin.NONE) =
        ImagePageLayout.layout(w, h, ImagesToPdfOptions(pageSize = size, orientation = orientation, margin = margin))

    private fun assertClose(expected: Float, actual: Float) = assertEquals(expected, actual, 0.01f)

    @Test
    fun `fit gives the page the picture's shape, long edge as long as A4's`() {
        val g = layout(4000, 3000, ImagePageSize.FIT)
        assertEquals(842, g.widthPt)
        assertEquals(632, g.heightPt)
        assertClose(0f, g.imageRect.left)
        assertClose(842f, g.imageRect.width)
        assertClose(631.5f, g.imageRect.height)
    }

    @Test
    fun `fit with a margin frames the picture without making the page bigger`() {
        val g = layout(1000, 1000, ImagePageSize.FIT, margin = ImageMargin.BIG)
        assertEquals(842, g.widthPt)
        assertEquals(842, g.heightPt)
        assertClose(36f, g.imageRect.left)
        assertClose(36f, g.imageRect.top)
        assertClose(770f, g.imageRect.width)
    }

    @Test
    fun `fit ignores orientation, since its page already has the picture's shape`() {
        assertEquals(layout(300, 900, ImagePageSize.FIT), layout(300, 900, ImagePageSize.FIT, ImageOrientation.LANDSCAPE))
    }

    @Test
    fun `A4 auto turns the sheet to match each picture`() {
        val tall = layout(3000, 4000, ImagePageSize.A4)
        assertEquals(595 to 842, tall.widthPt to tall.heightPt)
        val wide = layout(4000, 3000, ImagePageSize.A4)
        assertEquals(842 to 595, wide.widthPt to wide.heightPt)
    }

    @Test
    fun `a chosen orientation holds whatever the picture's shape`() {
        val g = layout(4000, 3000, ImagePageSize.A4, ImageOrientation.PORTRAIT)
        assertEquals(595 to 842, g.widthPt to g.heightPt)
        // Width-bound: 595 wide, 446.25 tall, centred top to bottom.
        assertClose(595f, g.imageRect.width)
        assertClose(446.25f, g.imageRect.height)
        assertClose((842 - 446.25f) / 2, g.imageRect.top)

        val l = layout(3000, 4000, ImagePageSize.LETTER, ImageOrientation.LANDSCAPE)
        assertEquals(792 to 612, l.widthPt to l.heightPt)
    }

    @Test
    fun `margins are kept on every side and the picture is centred`() {
        for (margin in ImageMargin.entries) {
            for ((w, h) in listOf(4000 to 3000, 3000 to 4000, 1000 to 1000, 100 to 5000)) {
                val g = layout(w, h, ImagePageSize.LETTER, margin = margin)
                val r = g.imageRect
                val m = margin.points.toFloat()
                assertTrue("$margin $w×$h left", r.left >= m - 0.01f)
                assertTrue("$margin $w×$h top", r.top >= m - 0.01f)
                assertTrue("$margin $w×$h right", r.right <= g.widthPt - m + 0.01f)
                assertTrue("$margin $w×$h bottom", r.bottom <= g.heightPt - m + 0.01f)
                assertClose(r.left, g.widthPt - r.right)
                assertClose(r.top, g.heightPt - r.bottom)
            }
        }
    }

    @Test
    fun `the picture is never stretched`() {
        for (size in ImagePageSize.entries) {
            for ((w, h) in listOf(4000 to 3000, 123 to 4567, 17 to 17)) {
                val r = layout(w, h, size, margin = ImageMargin.SMALL).imageRect
                assertEquals("$size $w×$h", w.toFloat() / h, r.width / r.height, 0.001f)
            }
        }
    }

    @Test
    fun `a small picture is scaled up to fill the sheet`() {
        val g = layout(100, 100, ImagePageSize.A4, margin = ImageMargin.NONE)
        assertClose(595f, g.imageRect.width)
    }
}
