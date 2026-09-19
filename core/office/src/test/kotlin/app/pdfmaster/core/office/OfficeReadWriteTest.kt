package app.pdfmaster.core.office

import app.pdfmaster.core.model.DocBlock
import app.pdfmaster.core.model.DocImage
import app.pdfmaster.core.model.DocumentFormat
import app.pdfmaster.core.model.PageSetup
import app.pdfmaster.core.model.ParagraphStyle
import app.pdfmaster.core.model.RichDocument
import app.pdfmaster.core.model.TextAlignment
import app.pdfmaster.core.model.TextRun
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The readers are checked against real files rather than ones this code wrote,
 * because a reader that only ever reads its own writer's output proves nothing
 * about the format. `sample.docx` and `sample.doc` were produced by macOS
 * `textutil` from the same HTML, so the two carry identical content in two
 * completely different containers.
 */
class OfficeReadWriteTest {

    private fun resource(name: String): ByteArray =
        checkNotNull(javaClass.classLoader?.getResourceAsStream(name)) { "missing fixture $name" }
            .use { it.readBytes() }

    // ---- .docx --------------------------------------------------------------

    private val docx: RichDocument by lazy { DocxReader().read(resource("sample.docx").inputStream()) }

    @Test
    fun `docx text arrives intact, including the characters that need escaping`() {
        val text = docx.plainText
        assertTrue(text, text.contains("Quarterly Report"))
        assertTrue(text, text.contains("Second Section"))
        assertTrue("special characters were mangled: $text", text.contains("café & co."))
    }

    @Test
    fun `docx headings come through as headings, not as body text`() {
        val heading = docx.blocks.filterIsInstance<DocBlock.Text>()
            .firstOrNull { it.runs.any { run -> run.text.contains("Quarterly Report") } }
        assertNotNull("the title paragraph was not found", heading)
        assertTrue(
            "expected a heading style, got ${heading!!.style}",
            heading.style.isHeading,
        )
    }

    @Test
    fun `docx bold and italic survive as run properties`() {
        val runs = docx.blocks.filterIsInstance<DocBlock.Text>().flatMap { it.runs }
        assertTrue("no bold run found", runs.any { it.bold && it.text.contains("bold") })
        assertTrue("no italic run found", runs.any { it.italic && it.text.contains("italic") })
    }

    @Test
    fun `a docx table is read as a table with its cells in place`() {
        // Built here rather than taken from the fixture: textutil flattens an
        // HTML table into paragraphs, so it cannot exercise w:tbl at all. This
        // is the markup Word itself writes.
        fun cell(text: String) = "<w:tc><w:p><w:r><w:t>$text</w:t></w:r></w:p></w:tc>"
        val body = "<w:tbl>" +
            "<w:tr>${cell("Region")}${cell("Total")}</w:tr>" +
            "<w:tr>${cell("North")}${cell("1200")}</w:tr>" +
            "</w:tbl>"

        val document = DocxReader().read(minimalDocx(body).inputStream())
        val table = document.blocks.filterIsInstance<DocBlock.Table>().firstOrNull()

        assertNotNull("the table was not read", table)
        assertEquals(2, table!!.rows.size)
        assertEquals(2, table.columnCount)
        assertEquals("Region", table.rows[0][0].joinToString("") { it.text })
        assertEquals("1200", table.rows[1][1].joinToString("") { it.text })
    }

    @Test
    fun `a heading styled by size and weight alone is still a heading`() {
        // No w:pStyle anywhere — the appearance is the only signal, which is how
        // Pages, TextEdit and every HTML export write a heading.
        val body = """
            <w:p><w:r><w:rPr><w:sz w:val="48"/><w:b/></w:rPr><w:t>Big Title</w:t></w:r></w:p>
            <w:p><w:r><w:rPr><w:sz w:val="24"/></w:rPr><w:t>Body copy set at eleven point, """ +
            """the size most of this document uses, which is what makes the line above stand out.</w:t></w:r></w:p>
        """.trimIndent()

        val blocks = DocxReader().read(minimalDocx(body).inputStream())
            .blocks.filterIsInstance<DocBlock.Text>()

        assertTrue("the large bold line was read as body text", blocks[0].style.isHeading)
        assertEquals("ordinary text was promoted to a heading", ParagraphStyle.BODY, blocks[1].style)
    }

    /** The smallest thing that is still a .docx: one part, one body. */
    private fun minimalDocx(bodyXml: String): ByteArray {
        val document = """<?xml version="1.0" encoding="UTF-8"?>""" +
            """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">""" +
            """<w:body>$bodyXml</w:body></w:document>"""
        val out = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("word/document.xml"))
            zip.write(document.toByteArray())
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    // ---- legacy .doc --------------------------------------------------------

    @Test
    fun `a legacy doc yields its text and not its undo history`() {
        val document = DocReader().read(resource("sample.doc"))
        val text = document.plainText

        assertTrue(text, text.contains("Quarterly Report"))
        assertTrue(text, text.contains("Second Section"))
        assertTrue(text, text.contains("First bullet item"))
        assertTrue("special characters were mangled: $text", text.contains("café"))

        // The piece table is the whole point: read the stream raw and control
        // bytes and stale fragments come with it.
        assertTrue("control characters leaked into the text", text.none { it.code in 1..8 })
        assertTrue("the reader should say what it could not carry", document.notes.isNotEmpty())
    }

    @Test
    fun `paragraphs in a legacy doc stay separate`() {
        val document = DocReader().read(resource("sample.doc"))
        val paragraphs = document.blocks.filterIsInstance<DocBlock.Text>()
            .map { block -> block.runs.joinToString("") { it.text } }
            .filter { it.isNotBlank() }
        assertTrue(
            "everything collapsed into one paragraph: $paragraphs",
            paragraphs.size >= 5,
        )
    }

    // ---- writing ------------------------------------------------------------

    @Test
    fun `a written docx reads back as what went in`() {
        val original = RichDocument(
            blocks = listOf(
                DocBlock.Text(listOf(TextRun("The Title")), ParagraphStyle.TITLE),
                DocBlock.Text(listOf(TextRun("Heading here")), ParagraphStyle.HEADING_1),
                DocBlock.Text(
                    listOf(
                        TextRun("plain "),
                        TextRun("bold", bold = true),
                        TextRun(" and "),
                        TextRun("italic", italic = true),
                    ),
                ),
                DocBlock.Text(listOf(TextRun("a bullet")), ParagraphStyle.BULLET),
                DocBlock.PageBreak,
                DocBlock.Text(listOf(TextRun("after the break"))),
                DocBlock.Table(
                    listOf(
                        listOf(listOf(TextRun("A")), listOf(TextRun("B"))),
                        listOf(listOf(TextRun("1")), listOf(TextRun("2"))),
                    ),
                ),
            ),
        )

        val bytes = ByteArrayOutputStream().also { DocxWriter().write(original, it) }.toByteArray()
        val reread = DocxReader().read(bytes.inputStream())

        assertTrue(reread.plainText.contains("The Title"))
        assertTrue(reread.plainText.contains("after the break"))

        val runs = reread.blocks.filterIsInstance<DocBlock.Text>().flatMap { it.runs }
        assertTrue("bold was lost", runs.any { it.bold && it.text == "bold" })
        assertTrue("italic was lost", runs.any { it.italic && it.text == "italic" })

        val styles = reread.blocks.filterIsInstance<DocBlock.Text>().map { it.style }
        assertTrue("the title lost its style", styles.contains(ParagraphStyle.TITLE))
        assertTrue("the heading lost its style", styles.contains(ParagraphStyle.HEADING_1))

        assertTrue("the page break was lost", reread.blocks.any { it is DocBlock.PageBreak })

        val table = reread.blocks.filterIsInstance<DocBlock.Table>().firstOrNull()
        assertNotNull("the table was lost", table)
        assertEquals(2, table!!.rows.size)
    }

    @Test
    fun `an image written into a docx comes back byte for byte`() {
        val pixels = ByteArray(256) { (it * 3 and 0xFF).toByte() }
        val original = RichDocument(
            blocks = listOf(DocBlock.Picture(0)),
            images = listOf(DocImage(pixels, "image/jpeg", 800, 1000)),
        )

        val bytes = ByteArrayOutputStream().also { DocxWriter().write(original, it) }.toByteArray()
        val reread = DocxReader().read(bytes.inputStream())

        assertEquals(1, reread.images.size)
        assertTrue("the image bytes changed", pixels.contentEquals(reread.images[0].bytes))
        assertTrue("the picture block was lost", reread.blocks.any { it is DocBlock.Picture })
    }

    @Test
    fun `control characters that XML cannot hold are dropped, not written`() {
        val original = RichDocument(
            blocks = listOf(DocBlock.Text(listOf(TextRun("before after")))),
        )
        val bytes = ByteArrayOutputStream().also { DocxWriter().write(original, it) }.toByteArray()
        // The test is that this parses at all — Word rejects the whole file otherwise.
        assertEquals("beforeafter", DocxReader().read(bytes.inputStream()).plainText.trim())
    }

    // ---- what a page looked like -------------------------------------------

    private fun roundTrip(document: RichDocument): RichDocument {
        val bytes = ByteArrayOutputStream().also { DocxWriter().write(document, it) }.toByteArray()
        return DocxReader().read(bytes.inputStream())
    }

    @Test
    fun `the sheet a document was set on survives a round trip`() {
        // US Letter with the margins a real résumé uses, none of them an inch.
        val letter = PageSetup(
            widthPt = 612f,
            heightPt = 792f,
            marginLeftPt = 36f,
            marginRightPt = 18f,
            marginTopPt = 35f,
            marginBottomPt = 48f,
        )
        val reread = roundTrip(
            RichDocument(blocks = listOf(DocBlock.Text(listOf(TextRun("Body")))), page = letter),
        )
        assertEquals(612f, reread.page.widthPt, 0.5f)
        assertEquals(792f, reread.page.heightPt, 0.5f)
        assertEquals(36f, reread.page.marginLeftPt, 0.5f)
        assertEquals(18f, reread.page.marginRightPt, 0.5f)
        assertEquals(35f, reread.page.marginTopPt, 0.5f)
        assertEquals(48f, reread.page.marginBottomPt, 0.5f)
    }

    @Test
    fun `a horizontal rule survives as a rule, not as an empty paragraph`() {
        val reread = roundTrip(
            RichDocument(
                blocks = listOf(
                    DocBlock.Text(listOf(TextRun("EXPERIENCE", bold = true, colorRgb = 0x1F3864))),
                    DocBlock.Rule(colorRgb = 0x1F3864, thicknessPt = 0.75f),
                    DocBlock.Text(listOf(TextRun("Body"))),
                ),
            ),
        )
        val rule = reread.blocks.filterIsInstance<DocBlock.Rule>().singleOrNull()
        assertNotNull("the rule came back as something else: ${reread.blocks}", rule)
        assertEquals(0x1F3864, rule!!.colorRgb)
        // Borders are measured in eighths of a point, so 0.75pt is 6 eighths.
        assertEquals(0.75f, rule.thicknessPt, 0.13f)
    }

    @Test
    fun `a run keeps its size and colour, not just its weight`() {
        val reread = roundTrip(
            RichDocument(
                blocks = listOf(
                    DocBlock.Text(
                        listOf(
                            TextRun("Pratham Asrani", bold = true, sizePt = 16.08f, colorRgb = 0x1F3864),
                            TextRun(" — engineer", sizePt = 10.08f),
                        ),
                    ),
                ),
            ),
        )
        val runs = reread.blocks.filterIsInstance<DocBlock.Text>().flatMap { it.runs }
        val name = runs.first { it.text.contains("Pratham") }
        assertEquals(16.08f, name.sizePt, 0.26f) // half-point resolution
        assertEquals(0x1F3864, name.colorRgb)
        assertTrue("the name lost its weight", name.bold)
        assertEquals(10.08f, runs.first { it.text.contains("engineer") }.sizePt, 0.26f)
    }

    @Test
    fun `a right tab stop comes back as a right tab stop`() {
        val reread = roundTrip(
            RichDocument(
                blocks = listOf(
                    DocBlock.Text(
                        runs = listOf(TextRun("Software Engineer\tJan 2024 – Present")),
                        hasRightTab = true,
                    ),
                ),
            ),
        )
        val paragraph = reread.blocks.filterIsInstance<DocBlock.Text>().first()
        assertTrue("the tab stop was dropped", paragraph.hasRightTab)
        assertTrue(
            "the tab itself was dropped: ${paragraph.runs.map { it.text }}",
            paragraph.runs.any { it.text.contains('\t') },
        )
    }

    @Test
    fun `a bullet list is written as a list Word will draw markers for`() {
        val original = RichDocument(
            blocks = listOf(
                DocBlock.Text(listOf(TextRun("Shipped the thing")), ParagraphStyle.BULLET),
                DocBlock.Text(listOf(TextRun("Then the other thing")), ParagraphStyle.BULLET),
            ),
        )
        val bytes = ByteArrayOutputStream().also { DocxWriter().write(original, it) }.toByteArray()

        // Word takes the marker from a numbering definition, not from the style:
        // without numbering.xml and a numPr the bullets silently vanish.
        val parts = mutableSetOf<String>()
        java.util.zip.ZipInputStream(bytes.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                parts += entry.name
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        assertTrue("numbering.xml was not written: $parts", parts.contains("word/numbering.xml"))

        val reread = DocxReader().read(bytes.inputStream())
        val bullets = reread.blocks.filterIsInstance<DocBlock.Text>()
        assertEquals(2, bullets.size)
        assertTrue("a bullet came back as ${bullets[0].style}", bullets.all { it.style.isList })
    }

    @Test
    fun `alignment and measured spacing survive a round trip`() {
        val reread = roundTrip(
            RichDocument(
                blocks = listOf(
                    DocBlock.Text(
                        runs = listOf(TextRun("Centred name")),
                        alignment = TextAlignment.CENTER,
                        spaceBeforePt = 12f,
                        spaceAfterPt = 6f,
                        indentPt = 18f,
                    ),
                ),
            ),
        )
        val paragraph = reread.blocks.filterIsInstance<DocBlock.Text>().first()
        assertEquals(TextAlignment.CENTER, paragraph.alignment)
        assertEquals(12f, paragraph.spaceBeforePt, 0.1f)
        assertEquals(6f, paragraph.spaceAfterPt, 0.1f)
        assertEquals(18f, paragraph.indentPt, 0.1f)
    }

    // ---- format sniffing ----------------------------------------------------

    @Test
    fun `formats are recognised by their bytes, not their file name`() {
        assertEquals(DocumentFormat.DOCX, DocumentFormat.sniff(resource("sample.docx"), "report.doc"))
        assertEquals(DocumentFormat.DOC, DocumentFormat.sniff(resource("sample.doc"), "report.docx"))
        assertEquals(
            DocumentFormat.PDF,
            DocumentFormat.sniff("%PDF-1.4\n".toByteArray(), "anything.docx"),
        )
        assertEquals(null, DocumentFormat.sniff(ByteArray(8), "notes.rtf"))
    }

    @Test
    fun `a file that is not a document is refused with a readable message`() {
        val error = runCatching { DocReader().read(ByteArray(600)) }.exceptionOrNull()
        assertTrue("expected an OfficeFormatException, got $error", error is OfficeFormatException)
        assertTrue(error!!.message!!.isNotBlank())
    }
}
