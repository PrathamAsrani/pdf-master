package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.Slide
import app.pdfmaster.core.model.SlideDeck
import app.pdfmaster.core.model.SlideRect
import app.pdfmaster.core.model.SlideShape
import app.pdfmaster.core.model.TextAlignment
import app.pdfmaster.core.model.TextRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * Slides to a PDF, and pages back to slides.
 *
 * Every assertion reads the written file back with the extractor rather than
 * trusting the writer, because the failure that matters is a page that renders
 * but has lost its text — searchable output is the whole reason this writer
 * exists instead of rendering each slide to a bitmap.
 */
class SlidePdfTest {

    private val faces = PdfFontFaces(
        regular = requireNotNull(javaClass.getResourceAsStream("/serif-regular.ttf")).use { it.readBytes() },
        bold = requireNotNull(javaClass.getResourceAsStream("/serif-bold.ttf")).use { it.readBytes() },
    )

    private fun write(deck: SlideDeck): ByteArray =
        ByteArrayOutputStream().also { SlidePdfWriter(faces).write(deck, it) }.toByteArray()

    private fun textOf(pdf: ByteArray, page: Int): String =
        PdfTextExtractor().extract(pdf).pages[page].blocks.joinToString(" ") { it.toString() }

    private fun slide(text: String, size: Float = 24f) = Slide(
        shapes = listOf(
            SlideShape.TextBox(
                rect = SlideRect(60f, 80f, 600f, 40f),
                runs = listOf(TextRun(text)),
                sizePt = size,
            )
        )
    )

    @Test
    fun `one page per slide, at the slide's own size`() {
        val deck = SlideDeck(
            slides = listOf(slide("One"), slide("Two"), slide("Three")),
            widthPt = 960f,
            heightPt = 540f,
        )
        val graph = PdfObjectGraph.parse(write(deck))
        val pages = graph.pages()

        assertEquals(3, pages.size)
        val box = graph.array(pages[0]["MediaBox"])!!.mapNotNull { graph.number(it)?.toFloat() }
        assertEquals("a widescreen deck must not land on portrait A4", 960f, box[2], 1f)
        assertEquals(540f, box[3], 1f)
    }

    @Test
    fun `a slide's words are real text, not a picture of text`() {
        val pdf = write(SlideDeck(slides = listOf(slide("Quarterly Review"))))
        assertTrue(
            "the words must be readable in the file",
            textOf(pdf, 0).contains("Quarterly Review"),
        )
    }

    @Test
    fun `a bulleted line is written with its bullet`() {
        val deck = SlideDeck(
            slides = listOf(
                Slide(
                    shapes = listOf(
                        SlideShape.TextBox(
                            rect = SlideRect(60f, 80f, 600f, 40f),
                            runs = listOf(TextRun("First point")),
                            sizePt = 20f,
                            bulleted = true,
                        )
                    )
                )
            )
        )
        val text = textOf(write(deck), 0)
        assertTrue("the point should be there: $text", text.contains("First point"))
        assertTrue("and so should its bullet: $text", text.contains("•"))
    }

    @Test
    fun `text longer than its box wraps inside it instead of running off the page`() {
        val deck = SlideDeck(
            slides = listOf(
                Slide(
                    shapes = listOf(
                        SlideShape.TextBox(
                            // Narrow on purpose: this cannot fit on one line.
                            rect = SlideRect(40f, 40f, 200f, 200f),
                            runs = listOf(TextRun("The north region grew fastest of all four regions this quarter")),
                            sizePt = 18f,
                        )
                    )
                )
            )
        )
        val pdf = write(deck)
        // Lines, not paragraphs: the extractor joins wrapped lines back into one
        // block, which is right for it and useless for measuring the wrap.
        val lines = PdfPageText().runs(pdf, 0)

        assertTrue("it should have wrapped onto several lines, got ${lines.size}", lines.size > 1)
        assertTrue("and every line must stay inside the box", lines.all { it.rect.width <= 205f })
        assertTrue(textOf(pdf, 0).contains("north region"))
    }

    @Test
    fun `a slide with nothing on it still produces a page`() {
        val pdf = write(SlideDeck(slides = listOf(Slide(), slide("Second"))))
        assertEquals(2, PdfObjectGraph.parse(pdf).pages().size)
    }

    @Test
    fun `an empty deck writes one page rather than an unopenable file`() {
        assertEquals(1, PdfObjectGraph.parse(write(SlideDeck())).pages().size)
    }

    @Test
    fun `alignment moves the text without moving it off the slide`() {
        val deck = SlideDeck(
            slides = listOf(
                Slide(
                    shapes = listOf(
                        SlideShape.TextBox(
                            rect = SlideRect(0f, 40f, 720f, 40f),
                            runs = listOf(TextRun("Centred")),
                            alignment = TextAlignment.CENTER,
                            sizePt = 24f,
                        )
                    )
                )
            ),
            widthPt = 720f,
        )
        val runs = PdfPageText().runs(write(deck), 0)
        val centred = runs.single()

        // Roughly centred, and certainly not at the left edge.
        val middle = centred.rect.left + centred.rect.width / 2f
        assertTrue("expected near 360, got $middle", kotlin.math.abs(middle - 360f) < 40f)
    }

    // ---- the other direction ------------------------------------------------

    @Test
    fun `a PDF's pages become slides carrying their text`() {
        val source = write(
            SlideDeck(slides = listOf(slide("Alpha"), slide("Beta")), widthPt = 960f, heightPt = 540f)
        )
        val extraction = PdfSlideExtractor().extract(source)

        assertEquals(2, extraction.deck.slides.size)
        assertEquals(960f, extraction.deck.widthPt, 1f)
        assertEquals(540f, extraction.deck.heightPt, 1f)
        assertTrue(extraction.deck.plainText.contains("Alpha"))
        assertTrue(extraction.deck.plainText.contains("Beta"))
        assertTrue("both pages had text", extraction.pagesWithoutText.isEmpty())
    }

    @Test
    fun `a page with no text layer is reported rather than coming back empty and silent`() {
        // plain.pdf's second page has text; a hand-built page with only a
        // rectangle has none, which is what a scan looks like.
        val pdf = pageWithNoText()
        val extraction = PdfSlideExtractor().extract(pdf)

        assertEquals(1, extraction.deck.slides.size)
        assertEquals(listOf(0), extraction.pagesWithoutText)
        assertTrue("nothing should be invented for it", extraction.deck.slides[0].isEmpty)
    }

    @Test
    fun `a slide keeps the position the page put its text at`() {
        val deck = SlideDeck(
            slides = listOf(
                Slide(
                    shapes = listOf(
                        SlideShape.TextBox(
                            rect = SlideRect(200f, 100f, 400f, 30f),
                            runs = listOf(TextRun("Placed")),
                            sizePt = 20f,
                        )
                    )
                )
            ),
            widthPt = 720f,
            heightPt = 540f,
        )
        val box = PdfSlideExtractor().extract(write(deck)).deck.slides.single()
            .shapes.filterIsInstance<SlideShape.TextBox>().single()

        assertEquals("left should be where it was written", 200f, box.rect.leftPt, 6f)
        assertTrue("and near the top it was written at", kotlin.math.abs(box.rect.topPt - 100f) < 20f)
    }

    @Test
    fun `a deck written from a PDF says nothing about pages it could not read`() {
        val extraction = PdfSlideExtractor().extract(byteArrayOf(1, 2, 3))
        assertTrue(extraction.deck.isEmpty)
        assertFalse(extraction.mixedPageSizes)
    }

    /** One page, 400x300, with a filled rectangle and not one glyph. */
    private fun pageWithNoText(): ByteArray {
        val content = "0.5 0.5 0.5 rg 20 20 200 100 re f\n".toByteArray(Charsets.ISO_8859_1)
        return buildString {
            append("%PDF-1.4\n")
            append("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
            append("2 0 obj\n<< /Type /Pages /Count 1 /Kids [3 0 R] >>\nendobj\n")
            append("3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 400 300] /Contents 4 0 R >>\nendobj\n")
            append("4 0 obj\n<< /Length ${content.size} >>\nstream\n")
            append(String(content, Charsets.ISO_8859_1))
            append("\nendstream\nendobj\n")
            append("trailer\n<< /Size 5 /Root 1 0 R >>\n%%EOF\n")
        }.toByteArray(Charsets.ISO_8859_1)
    }
}
