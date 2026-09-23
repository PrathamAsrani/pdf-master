package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.EditPoint
import app.pdfmaster.core.model.EditRect
import app.pdfmaster.core.model.InkEdit
import app.pdfmaster.core.model.ShapeEdit
import app.pdfmaster.core.model.ShapeKind
import app.pdfmaster.core.model.TextEdit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The editor draws onto someone else's file, so what matters is what it leaves
 * alone: the pages, their content, and any text already on them. plain.pdf is
 * the same two-page fixture the unlocker tests use.
 */
class PdfEditorTest {

    private val faces = PdfFontFaces(
        regular = requireNotNull(javaClass.getResourceAsStream("/serif-regular.ttf")).use { it.readBytes() },
        bold = requireNotNull(javaClass.getResourceAsStream("/serif-bold.ttf")).use { it.readBytes() },
    )
    private val editor = PdfEditor(faces)
    private val source = requireNotNull(javaClass.getResourceAsStream("/protected/plain.pdf")).use { it.readBytes() }

    private fun ByteArray.text() = String(this, Charsets.ISO_8859_1)

    /** Everything drawn on a page, filters undone. */
    private fun contentOf(pdf: ByteArray, pageIndex: Int): String {
        val graph = PdfObjectGraph.parse(pdf)
        val page = graph.pages()[pageIndex]
        val contents = graph.resolve(page["Contents"])
        val streams = when (contents) {
            is PdfArrayObject -> contents.items.mapNotNull { graph.resolve(it) as? PdfStreamObject }
            is PdfStreamObject -> listOf(contents)
            else -> emptyList()
        }
        return streams.joinToString("\n") { graph.decoded(it).text() }
    }

    @Test
    fun `an added shape is drawn and the original page survives`() {
        val edited = editor.apply(
            source,
            listOf(
                ShapeEdit(
                    pageIndex = 0,
                    rect = EditRect(20f, 30f, 100f, 40f),
                    kind = ShapeKind.RECTANGLE,
                    fillArgb = 0xFFFF0000.toInt(),
                )
            ),
        )

        assertEquals(2, PdfObjectGraph.parse(edited).pages().size)
        val page = contentOf(edited, 0)
        // What was there before.
        assertTrue(page, page.contains("(Quarterly report page one) Tj"))
        // And what was added: the rectangle, filled and stroked.
        assertTrue(page, page.contains("20 30 100 40 re"))
        assertTrue(page, page.contains("1 0 0 rg"))
        assertTrue(page, page.contains("B\n"))
        // The second page was not touched at all.
        assertEquals(contentOf(source, 1), contentOf(edited, 1))
    }

    @Test
    fun `added text is real text with an embedded subsetted font`() {
        val edited = editor.apply(
            source,
            listOf(TextEdit(pageIndex = 1, rect = EditRect(40f, 50f, 300f, 100f), text = "Approved")),
        )

        val page = contentOf(edited, 1)
        assertTrue(page, page.contains("BT /PmEdR 12 Tf"))
        assertTrue(page, page.contains("Tj ET"))

        val graph = PdfObjectGraph.parse(edited)
        val resources = graph.dictionary(graph.pages()[1]["Resources"])
        val font = graph.dictionary(graph.dictionary(resources?.get("Font"))?.get("PmEdR"))
        assertNotNull("the page must name the added font", font)
        assertEquals("Type0", (font?.get("Subtype") as? PdfNameObject)?.name)
        assertEquals("Identity-H", (font?.get("Encoding") as? PdfNameObject)?.name)
        // The face went in, and only the glyphs that were used.
        assertTrue(edited.text().contains("/FontFile2"))
        assertTrue("a subset must be smaller than the whole face", edited.size < source.size + faces.regular.size)
    }

    @Test
    fun `text is encoded against the subsetted font, not the original glyph numbers`() {
        val edited = editor.apply(
            source,
            listOf(TextEdit(pageIndex = 0, rect = EditRect(10f, 10f, 200f, 40f), text = "AB")),
        )

        val hex = Regex("Tm <([0-9A-F]+)> Tj").find(contentOf(edited, 0))?.groupValues?.get(1)
        assertNotNull("the text should be written as glyph numbers", hex)
        val glyphs = hex!!.chunked(4).map { it.toInt(16) }
        assertEquals(2, glyphs.size)
        // A subset numbers its glyphs from 1; the original face's numbers for
        // A and B are far higher, so this is what catches encoding too early.
        assertTrue("glyphs $glyphs should be subset numbers", glyphs.all { it in 1..8 })
    }

    @Test
    fun `a freehand stroke becomes a path`() {
        val edited = editor.apply(
            source,
            listOf(
                InkEdit(
                    pageIndex = 0,
                    points = listOf(EditPoint(10f, 10f), EditPoint(20f, 25f), EditPoint(35f, 15f)),
                    strokeWidthPt = 3f,
                )
            ),
        )

        val page = contentOf(edited, 0)
        assertTrue(page, page.contains("10 10 m"))
        assertTrue(page, page.contains("20 25 l"))
        assertTrue(page, page.contains("35 15 l"))
        assertTrue(page, page.contains("3 w 1 J 1 j"))
    }

    @Test
    fun `edits are placed from the top-left of the page`() {
        val edited = editor.apply(
            source,
            listOf(ShapeEdit(pageIndex = 0, rect = EditRect(0f, 0f, 10f, 10f), kind = ShapeKind.RECTANGLE)),
        )
        // plain.pdf is 300x200. Top-left in display terms is y=200 in PDF terms,
        // which the page matrix has to supply.
        assertTrue(contentOf(edited, 0).contains("1 0 0 -1 0 200 cm"))
    }

    @Test
    fun `no edits means the file is returned untouched`() {
        assertTrue(editor.apply(source, emptyList()) === source)
    }

    @Test
    fun `an edit on a page that does not exist is ignored`() {
        val edited = editor.apply(
            source,
            listOf(ShapeEdit(pageIndex = 9, rect = EditRect(0f, 0f, 5f, 5f), kind = ShapeKind.ELLIPSE)),
        )
        assertEquals(2, PdfObjectGraph.parse(edited).pages().size)
        assertEquals(contentOf(source, 0), contentOf(edited, 0))
    }
}
