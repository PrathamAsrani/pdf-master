package app.pdfmaster.core.office

import app.pdfmaster.core.model.DocBlock
import app.pdfmaster.core.model.ParagraphStyle
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * How a paragraph's appearance is decided.
 *
 * Two mistakes here cost a document its whole structure, and both were
 * shipping: a list whose numbering lives in its *style* rather than on the
 * paragraph came out as body text with no bullets at all, and one large phrase
 * in the middle of a paragraph was promoted to a heading.
 */
class DocxStyleTest {

    private fun docx(body: String): ByteArray {
        val document = """<?xml version="1.0" encoding="UTF-8"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
<w:body>$body</w:body></w:document>"""
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write(document.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    private fun para(style: String?, text: String, bold: Boolean = false, sizeHalfPoints: Int? = null): String {
        val pPr = style?.let("""<w:pPr><w:pStyle w:val="%s"/></w:pPr>"""::format).orEmpty()
        val rPr = buildString {
            if (bold || sizeHalfPoints != null) {
                append("<w:rPr>")
                if (bold) append("<w:b/>")
                sizeHalfPoints?.let { append("""<w:sz w:val="$it"/>""") }
                append("</w:rPr>")
            }
        }
        return "<w:p>$pPr<w:r>$rPr<w:t>$text</w:t></w:r></w:p>"
    }

    private fun read(body: String): List<DocBlock.Text> =
        DocxReader().read(docx(body).inputStream()).blocks.filterIsInstance<DocBlock.Text>()

    @Test
    fun `a list styled ListBullet is a bullet, not body text`() {
        val blocks = read(para("ListBullet", "One") + para("ListBullet", "Two"))
        assertEquals(listOf(ParagraphStyle.BULLET, ParagraphStyle.BULLET), blocks.map { it.style })
    }

    @Test
    fun `a list styled ListNumber is numbered, and counts up`() {
        val blocks = read(
            para("ListNumber", "One") + para("ListNumber", "Two") + para("ListNumber", "Three")
        )
        assertEquals(listOf(ParagraphStyle.NUMBERED, ParagraphStyle.NUMBERED, ParagraphStyle.NUMBERED), blocks.map { it.style })
        assertEquals(listOf(1, 2, 3), blocks.map { it.number })
    }

    @Test
    fun `a list style's trailing digit is its nesting level`() {
        val blocks = read(
            para("ListBullet", "Top") + para("ListBullet2", "In one") + para("ListBullet3", "In two")
        )
        assertEquals(listOf(0, 1, 2), blocks.map { it.indent })
    }

    @Test
    fun `ListNumber is not mistaken for a bullet because it contains List`() {
        assertEquals(ParagraphStyle.NUMBERED, read(para("ListNumber", "One")).single().style)
        assertEquals(ParagraphStyle.BULLET, read(para("ListParagraph", "One")).single().style)
    }

    @Test
    fun `a large phrase that is not bold stays body text`() {
        // Body at 10pt, then one 20pt run. A document that sets a phrase large
        // means it to be large, not to be a heading.
        val body = para(null, "Ordinary text that establishes the body size for this document", sizeHalfPoints = 20) +
            para(null, "Large red text", sizeHalfPoints = 40)
        assertEquals(ParagraphStyle.BODY, read(body).last().style)
    }

    @Test
    fun `a large bold phrase is still recognised as a heading`() {
        // The case the inference exists for: files that fake headings with size
        // and weight instead of a named style.
        val body = para(null, "Ordinary text that establishes the body size for this document", sizeHalfPoints = 20) +
            para(null, "Section Title", bold = true, sizeHalfPoints = 40)
        assertEquals(ParagraphStyle.HEADING_1, read(body).last().style)
    }

    @Test
    fun `a named heading style still wins over everything`() {
        assertEquals(ParagraphStyle.HEADING_1, read(para("Heading1", "Chapter")).single().style)
        assertEquals(ParagraphStyle.TITLE, read(para("Title", "The Document")).single().style)
    }
}
