package app.pdfmaster.core.office

import app.pdfmaster.core.model.DocBlock
import app.pdfmaster.core.model.ParagraphStyle
import app.pdfmaster.core.model.RichDocument
import app.pdfmaster.core.model.TextAlignment
import app.pdfmaster.core.model.TextRun
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The check that runs at the end of every conversion.
 *
 * Its value is that it uses the *reader* to judge the *writer*, so a structure
 * the writer cannot express is caught by the only thing that would notice.
 */
class ConversionAuditTest {

    private fun body(text: String, style: ParagraphStyle = ParagraphStyle.BODY) =
        DocBlock.Text(listOf(TextRun(text)), style)

    private val document = RichDocument(
        blocks = listOf(
            body("Quarterly Report", ParagraphStyle.TITLE),
            body("Summary", ParagraphStyle.HEADING_1),
            body("Revenue rose across every region during the period under review."),
            body("North America led the way", ParagraphStyle.BULLET),
            body("Europe followed closely", ParagraphStyle.BULLET),
        ),
    )

    @Test
    fun `a document written and read back scores as a match`() {
        val bytes = ByteArrayOutputStream()
            .also { DocxWriter().write(document, it) }
            .toByteArray()
        val score = ConversionAudit.compare(document, DocxReader().read(bytes.inputStream()))

        assertTrue("text was lost: ${score.text}", score.text >= 0.98f)
        assertTrue("scored only ${score.percent}%", score.overall >= ConversionAudit.ACCEPTABLE)
    }

    @Test
    fun `losing text drives the score down`() {
        val truncated = document.copy(blocks = document.blocks.take(2))
        val score = ConversionAudit.compare(document, truncated)
        assertTrue("dropping half the document still scored ${score.percent}%", score.overall < 0.8f)
    }

    @Test
    fun `polish never centres a list item`() {
        val skewed = RichDocument(
            blocks = listOf(
                DocBlock.Text(
                    listOf(TextRun("a bullet that looked centred")),
                    ParagraphStyle.BULLET,
                    alignment = TextAlignment.CENTER,
                ),
            ),
        )
        val polished = ConversionAudit.polish(skewed)
        assertEquals(
            TextAlignment.START,
            (polished.blocks[0] as DocBlock.Text).alignment,
        )
    }

    @Test
    fun `polish collapses runs of blank paragraphs and trims the edges`() {
        val padded = RichDocument(
            blocks = listOf(
                body(""), body(""),
                body("real content"),
                body(""), body(""), body(""),
                body("more content"),
                body(""), body(""),
            ),
        )
        val polished = ConversionAudit.polish(padded)
        val texts = polished.blocks.filterIsInstance<DocBlock.Text>()

        assertTrue("leading blanks survived", !texts.first().isBlank)
        assertTrue("trailing blanks survived", !texts.last().isBlank)
        assertEquals("blank runs were not collapsed", 1, texts.count { it.isBlank })
    }

    @Test
    fun `simplify drops every measurement but keeps the words and the outline`() {
        val measured = RichDocument(
            blocks = listOf(
                DocBlock.Text(
                    listOf(TextRun("job title\tJan 2025")),
                    ParagraphStyle.BULLET,
                    alignment = TextAlignment.CENTER,
                    indentPt = 287f,
                    hangingIndentPt = 40f,
                    hasRightTab = true,
                ),
            ),
        )
        val simple = ConversionAudit.simplify(measured).blocks[0] as DocBlock.Text

        assertEquals(0f, simple.indentPt, 0.01f)
        assertEquals(0f, simple.hangingIndentPt, 0.01f)
        assertTrue("the right tab survived", !simple.hasRightTab)
        assertEquals(TextAlignment.START, simple.alignment)
        assertEquals(ParagraphStyle.BULLET, simple.style)
        assertTrue("a tab was left in the text", simple.runs.none { it.text.contains('\t') })
        assertTrue("the words changed", simple.runs.joinToString("") { it.text }.contains("job title"))
    }

    @Test
    fun `spacing comes out consistent rather than measured`() {
        val uneven = RichDocument(
            blocks = listOf(
                body("first", ParagraphStyle.BODY).copy(spaceBeforePt = 23f),
                body("second", ParagraphStyle.BODY).copy(spaceBeforePt = 6f),
                body("third", ParagraphStyle.BODY).copy(spaceBeforePt = 30f),
            ),
        )
        val spacings = ConversionAudit.polish(uneven).blocks
            .filterIsInstance<DocBlock.Text>()
            .map { it.spaceBeforePt }
            .distinct()
        assertEquals("body paragraphs should all be spaced alike", 1, spacings.size)
    }
}
