package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.EditRect
import app.pdfmaster.core.model.EraseEdit
import app.pdfmaster.core.model.ShapeEdit
import app.pdfmaster.core.model.ShapeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Removal has one test that matters above the rest: after erasing a line, the
 * words must be gone from the *file*, not merely hidden. Every assertion here
 * reads the result back with the extractor, which is what a search, a
 * copy-and-paste or someone with a text editor would see.
 *
 * plain.pdf is 300x200 with "Quarterly report page one" drawn at (20, 150) in
 * PDF space — 20pt from the left, 50pt down the page.
 */
class PdfEraseTest {

    private val faces = PdfFontFaces(
        regular = requireNotNull(javaClass.getResourceAsStream("/serif-regular.ttf")).use { it.readBytes() },
    )
    private val editor = PdfEditor(faces)
    private val source = requireNotNull(javaClass.getResourceAsStream("/protected/plain.pdf")).use { it.readBytes() }

    private fun textOf(pdf: ByteArray, pageIndex: Int): String =
        PdfTextExtractor().extract(pdf).pages[pageIndex].blocks.joinToString(" ") { block ->
            block.toString()
        }

    private fun rawText(pdf: ByteArray) = String(pdf, Charsets.ISO_8859_1)

    @Test
    fun `erasing a line takes the words out of the file, not just out of sight`() {
        val edited = editor.apply(
            source,
            listOf(EraseEdit(pageIndex = 0, rect = EditRect(0f, 30f, 300f, 40f))),
        )

        assertFalse(
            "the erased words should not be recoverable",
            textOf(edited, 0).contains("Quarterly report"),
        )
        // And nothing that draws them is left anywhere in the file.
        assertFalse(rawText(edited).contains("(Quarterly report page one)"))
        // The other page is untouched.
        assertTrue(textOf(edited, 1).contains("Second page is confidential"))
    }

    @Test
    fun `text outside the erased area stays exactly where it was`() {
        // An area over the top of the page, well above the text baseline.
        val edited = editor.apply(
            source,
            listOf(EraseEdit(pageIndex = 0, rect = EditRect(0f, 0f, 300f, 20f))),
        )
        assertTrue(textOf(edited, 0).contains("Quarterly report page one"))
    }

    @Test
    fun `an erase and an addition in the same place leave only the addition`() {
        val edited = editor.apply(
            source,
            listOf(
                EraseEdit(pageIndex = 0, rect = EditRect(0f, 30f, 300f, 40f)),
                ShapeEdit(
                    pageIndex = 0,
                    rect = EditRect(10f, 35f, 120f, 20f),
                    kind = ShapeKind.RECTANGLE,
                    fillArgb = 0xFF00FF00.toInt(),
                ),
            ),
        )

        assertFalse(textOf(edited, 0).contains("Quarterly report"))
        assertTrue(rawText(edited).contains("0 1 0 rg") || rawText(edited).contains("FlateDecode"))
        assertEquals(2, PdfObjectGraph.parse(edited).pages().size)
    }

    @Test
    fun `erasing part of a line keeps the rest of it`() {
        // The left third of the line only.
        val edited = editor.apply(
            source,
            listOf(EraseEdit(pageIndex = 0, rect = EditRect(0f, 30f, 70f, 40f))),
        )

        val text = textOf(edited, 0)
        assertFalse("the first words should be gone: $text", text.contains("Quarterly"))
        assertTrue("the rest of the line should remain: $text", text.contains("page one"))
    }

    @Test
    fun `erasing text leaves the background it was printed on`() {
        // A tinted band with a word on top of it: the word goes, the band stays.
        val content = "0.9 0.9 0.6 rg 40 120 220 30 re f\n" +
            "BT /F1 12 Tf 1 0 0 1 50 130 Tm (Highlighted) Tj ET\n"
        val pdf = handBuiltPdf(content)

        val edited = editor.apply(
            pdf,
            listOf(EraseEdit(pageIndex = 0, rect = EditRect(30f, 55f, 250f, 45f))),
        )
        val drawn = contentOf(edited)

        assertFalse("the word should be gone: $drawn", drawn.contains("(Highlighted) Tj"))
        assertTrue("the band it sat on must stay: $drawn", drawn.contains("40 120 220 30 re"))
        assertTrue("and stay filled in its own colour", drawn.contains("0.9 0.9 0.6 rg"))
    }

    private fun contentOf(pdf: ByteArray): String {
        val graph = PdfObjectGraph.parse(pdf)
        val page = graph.pages()[0]
        val contents = graph.resolve(page["Contents"])
        val streams = when (contents) {
            is PdfArrayObject -> contents.items.mapNotNull { graph.resolve(it) as? PdfStreamObject }
            is PdfStreamObject -> listOf(contents)
            else -> emptyList()
        }
        return streams.joinToString("\n") { String(graph.decoded(it), Charsets.ISO_8859_1) }
    }

    private fun handBuiltPdf(operations: String): ByteArray {
        val content = operations.toByteArray(Charsets.ISO_8859_1)
        val body = StringBuilder()
        body.append("%PDF-1.4\n")
        body.append("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        body.append("2 0 obj\n<< /Type /Pages /Count 1 /Kids [3 0 R] >>\nendobj\n")
        body.append(
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 200] " +
                "/Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>\nendobj\n",
        )
        body.append(
            "4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica " +
                "/Encoding /WinAnsiEncoding >>\nendobj\n",
        )
        body.append("5 0 obj\n<< /Length ${content.size} >>\nstream\n")
        body.append(operations)
        body.append("\nendstream\nendobj\n")
        body.append("trailer\n<< /Size 6 /Root 1 0 R >>\n%%EOF\n")
        return body.toString().toByteArray(Charsets.ISO_8859_1)
    }

    @Test
    fun `an erase over nothing changes nothing that can be read`() {
        val edited = editor.apply(
            source,
            listOf(EraseEdit(pageIndex = 0, rect = EditRect(250f, 180f, 40f, 15f))),
        )
        assertTrue(textOf(edited, 0).contains("Quarterly report page one"))
    }
}
