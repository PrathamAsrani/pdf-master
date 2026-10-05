package app.pdfmaster.core.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sizing and naming decisions behind PDF to JPG. */
class PdfImageExporterTest {

    @Test
    fun `a page is drawn at the dpi asked for`() {
        // A4 at 150 dpi is 1240 × 1754; at 300 dpi 2480 × 3508.
        val normal = PdfImageExporter.renderSize(595f, 842f, 150)
        assertEquals(1239 to 1754, normal.width to normal.height)
        assertFalse(normal.downscaled)
        val high = PdfImageExporter.renderSize(595f, 842f, 300)
        assertEquals(2479 to 3508, high.width to high.height)
    }

    @Test
    fun `a poster is drawn as large as memory allows, keeping its shape, and says so`() {
        // A0 at 300 dpi would be about 140 megapixels.
        val size = PdfImageExporter.renderSize(2384f, 3370f, 300)
        assertTrue(size.downscaled)
        assertTrue(size.width.toLong() * size.height <= PdfImageExporter.MAX_PAGE_PIXELS)
        assertEquals(2384f / 3370f, size.width.toFloat() / size.height, 0.002f)
    }

    @Test
    fun `file names are safe and keep the document's name`() {
        assertEquals("Report", PdfImageExporter.baseName("Report.pdf"))
        assertEquals("Report", PdfImageExporter.baseName("Report.PDF"))
        assertEquals("Q3-Q4 figures", PdfImageExporter.baseName("Q3/Q4 figures.pdf"))
        assertEquals("a-b-c", PdfImageExporter.baseName("a:b*c"))
        assertEquals("Document", PdfImageExporter.baseName(" .pdf"))
        assertEquals("Document.hidden", PdfImageExporter.baseName(".hidden"))
        assertEquals(60, PdfImageExporter.baseName("x".repeat(200) + ".pdf").length)
    }
}
