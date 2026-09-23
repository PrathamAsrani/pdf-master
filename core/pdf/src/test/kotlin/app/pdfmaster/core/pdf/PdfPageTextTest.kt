package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.EraseEdit
import app.pdfmaster.core.model.TextEdit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Editing existing text stands on this: the geometry reported for a run has to
 * be the geometry the eraser needs, or replacing a line either misses it or
 * takes the line above with it.
 *
 * plain.pdf draws "Quarterly report page one" at x=20, baseline y=150 on a
 * 300x200 page, so in display terms it sits 20pt from the left and 50pt down.
 */
class PdfPageTextTest {

    private val source = requireNotNull(javaClass.getResourceAsStream("/protected/plain.pdf")).use { it.readBytes() }
    private val faces = PdfFontFaces(
        regular = requireNotNull(javaClass.getResourceAsStream("/serif-regular.ttf")).use { it.readBytes() },
    )

    @Test
    fun `a run is reported with its words, place and size`() {
        val runs = PdfPageText().runs(source, 0)
        assertEquals(1, runs.size)

        val run = runs.first()
        assertTrue(run.text, run.text.contains("Quarterly report page one"))
        assertEquals(20f, run.rect.left, 1f)
        // Baseline 150 on a 200-tall page, so the box bottom is 50pt down.
        assertEquals(50f, run.rect.bottom, 1f)
        assertTrue("size ${run.sizePt}", run.sizePt in 8f..16f)
        assertTrue("width ${run.rect.width}", run.rect.width > 80f)
        assertEquals(0xFF000000.toInt(), run.colorArgb)
    }

    @Test
    fun `erasing the reported rectangle removes exactly that run`() {
        val run = PdfPageText().runs(source, 0).first()
        val edited = PdfEditor(faces).apply(source, listOf(EraseEdit(pageIndex = 0, rect = run.rect)))

        val after = PdfPageText().runs(edited, 0)
        assertTrue("the run should be gone, found: ${after.map { it.text }}", after.none { it.text.contains("Quarterly") })
        assertFalse(String(edited, Charsets.ISO_8859_1).contains("(Quarterly report page one)"))
    }

    @Test
    fun `replacing a run puts new words in the old place`() {
        val run = PdfPageText().runs(source, 0).first()
        val edited = PdfEditor(faces).apply(
            source,
            listOf(
                EraseEdit(pageIndex = 0, rect = run.rect),
                TextEdit(
                    pageIndex = 0,
                    rect = run.rect.copy(width = run.rect.width * 2f),
                    text = "Amended heading",
                    sizePt = run.sizePt,
                    colorArgb = run.colorArgb,
                ),
            ),
        )

        val after = PdfPageText().runs(edited, 0)
        val replacement = after.firstOrNull { it.text.contains("Amended heading") }
        assertTrue("replacement missing, found: ${after.map { it.text }}", replacement != null)
        assertEquals(run.rect.left, replacement!!.rect.left, 2f)
        assertEquals(run.sizePt, replacement.sizePt, 1.5f)
    }

    @Test
    fun `fragments of one line come back as the line a reader sees`() {
        // Real documents draw a heading in pieces — a font change, a kerned
        // pair, a pen move. Handing "&" back to be edited is useless.
        fun at(x: String, text: String) = "BT /F1 10 Tf 1 0 0 1 $x 700 Tm ($text) Tj ET\n"
        val pdf = handBuiltPdf(
            at("100", "RAG") + at("119", "&") + at("127", "LLM") + at("150", "Systems") +
                // A second line, far below: it must stay separate.
                "BT /F1 10 Tf 1 0 0 1 100 600 Tm (Second line) Tj ET\n",
        )

        val runs = PdfPageText().runs(pdf, 0)
        assertEquals("expected two lines, got " + runs.map { it.text }, 2, runs.size)
        assertEquals("RAG & LLM Systems", runs[0].text.trim())
        assertEquals("Second line", runs[1].text.trim())
        assertTrue("the joined line spans all of it", runs[0].rect.width > 60f)
    }

    @Test
    fun `columns far apart are not joined into one line`() {
        fun at(x: String, text: String) = "BT /F1 10 Tf 1 0 0 1 $x 700 Tm ($text) Tj ET\n"
        // Same baseline, but a table's width apart.
        val runs = PdfPageText().runs(handBuiltPdf(at("100", "Left") + at("400", "Right")), 0)
        assertEquals(runs.map { it.text }.toString(), 2, runs.size)
    }

    private fun handBuiltPdf(operations: String): ByteArray {
        val content = operations.toByteArray(Charsets.ISO_8859_1)
        val body = StringBuilder()
        body.append("%PDF-1.4\n")
        body.append("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        body.append("2 0 obj\n<< /Type /Pages /Count 1 /Kids [3 0 R] >>\nendobj\n")
        body.append(
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] " +
                "/Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>\nendobj\n",
        )
        body.append(
            "4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica " +
                "/Encoding /WinAnsiEncoding >>\nendobj\n",
        )
        body.append("5 0 obj\n<< /Length ${content.size} >>\nstream\n")
        body.append(operations)
        body.append("\nendstream\nendobj\n%%EOF\n")
        return body.toString().toByteArray(Charsets.ISO_8859_1)
    }

    @Test
    fun `a page with no text reports none`() {
        assertTrue(PdfPageText().runs(ByteArray(0), 0).isEmpty())
    }
}
