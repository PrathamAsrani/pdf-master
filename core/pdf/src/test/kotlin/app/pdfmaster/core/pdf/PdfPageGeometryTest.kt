package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.PageSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPageGeometryTest {

    @Test
    fun `portrait photo on A4 keeps A4 portrait stock`() {
        val g = PdfPageGeometry.geometryFor(PageSize.A4, imageWidthPx = 2000, imageHeightPx = 3000)
        assertEquals(595, g.widthPt)
        assertEquals(842, g.heightPt)
    }

    @Test
    fun `landscape photo turns the sheet instead of letterboxing it`() {
        val g = PdfPageGeometry.geometryFor(PageSize.A4, imageWidthPx = 3000, imageHeightPx = 2000)
        assertEquals(842, g.widthPt)
        assertEquals(595, g.heightPt)
    }

    @Test
    fun `image is centred and never overflows the page`() {
        val g = PdfPageGeometry.geometryFor(PageSize.LETTER, imageWidthPx = 1000, imageHeightPx = 4000)
        assertTrue(g.imageRect.left >= 0f)
        assertTrue(g.imageRect.top >= -0.01f)
        assertTrue(g.imageRect.right <= g.widthPt + 0.01f)
        assertTrue(g.imageRect.bottom <= g.heightPt + 0.01f)
        // Centred: equal margins left and right.
        assertEquals(g.imageRect.left, g.widthPt - g.imageRect.right, 0.01f)
    }

    @Test
    fun `original page size matches the photo aspect exactly`() {
        val g = PdfPageGeometry.geometryFor(PageSize.ORIGINAL, imageWidthPx = 1600, imageHeightPx = 1200)
        assertEquals(4f / 3f, g.widthPt.toFloat() / g.heightPt.toFloat(), 0.01f)
        assertEquals(0f, g.imageRect.left, 0.001f)
        assertEquals(g.widthPt.toFloat(), g.imageRect.right, 0.001f)
    }

    @Test
    fun `square image on A4 is letterboxed vertically, not stretched`() {
        val g = PdfPageGeometry.geometryFor(PageSize.A4, imageWidthPx = 1000, imageHeightPx = 1000)
        assertEquals(g.imageRect.width, g.imageRect.height, 0.01f)
    }
}
