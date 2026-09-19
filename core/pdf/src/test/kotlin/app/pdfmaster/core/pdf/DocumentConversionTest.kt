package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.DocBlock
import app.pdfmaster.core.model.ParagraphStyle
import app.pdfmaster.core.model.RichDocument
import app.pdfmaster.core.model.TextRun
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The converter's two halves, checked against each other.
 *
 * Writing a PDF and reading it back is a strong test precisely because the two
 * sides share no code: the writer lays glyphs at coordinates and the extractor
 * has to work out from those coordinates alone that they formed a sentence. If
 * either the font encoding or the geometry is wrong, the text does not survive
 * the trip.
 */
class DocumentConversionTest {

    private fun resource(name: String): ByteArray =
        checkNotNull(javaClass.classLoader?.getResourceAsStream(name)) { "missing $name" }
            .use { it.readBytes() }

    private val faces by lazy {
        PdfFontFaces(regular = resource("serif-regular.ttf"), bold = resource("serif-bold.ttf"))
    }

    private fun write(document: RichDocument): ByteArray =
        ByteArrayOutputStream().also { DocumentPdfWriter(faces).write(document, it) }.toByteArray()

    private val sample = RichDocument(
        blocks = listOf(
            DocBlock.Text(listOf(TextRun("Quarterly Report")), ParagraphStyle.TITLE),
            DocBlock.Text(listOf(TextRun("Summary")), ParagraphStyle.HEADING_1),
            DocBlock.Text(
                listOf(
                    TextRun("Revenue rose across "),
                    TextRun("every region", bold = true),
                    TextRun(" during the period under review, and the board expects that trend to hold."),
                ),
            ),
            DocBlock.Text(listOf(TextRun("North America led the way")), ParagraphStyle.BULLET),
            DocBlock.Text(listOf(TextRun("Europe followed closely")), ParagraphStyle.BULLET),
            DocBlock.PageBreak,
            DocBlock.Text(listOf(TextRun("Outlook")), ParagraphStyle.HEADING_1),
            DocBlock.Text(listOf(TextRun("The second half looks similar to the first."))),
        ),
    )

    // ---- the file itself ----------------------------------------------------

    @Test
    fun `the written file is a PDF with embedded, subsetted fonts`() {
        val bytes = write(sample)
        val text = String(bytes, Charsets.ISO_8859_1)

        assertTrue(text.startsWith("%PDF-"))
        assertTrue(text.trimEnd().endsWith("%%EOF"))
        assertTrue("no embedded font program", text.contains("/FontFile2"))
        assertTrue("not a composite font", text.contains("/Subtype /CIDFontType2"))
        assertTrue("no ToUnicode map — the text would not be copyable", text.contains("/ToUnicode"))
        assertTrue("expected Identity-H encoding", text.contains("/Identity-H"))
    }

    @Test
    fun `subsetting keeps the file far smaller than the fonts it draws with`() {
        val bytes = write(sample)
        val fontBytes = faces.regular.size + faces.bold!!.size

        assertTrue(
            "the whole face was embedded: ${bytes.size} bytes against $fontBytes of font",
            bytes.size < fontBytes / 4,
        )
        // A short document has no business being large.
        assertTrue("unexpectedly large: ${bytes.size}", bytes.size < 60_000)
    }

    @Test
    fun `a page break starts a new page`() {
        val pages = PdfTextExtractor().extract(write(sample)).pageCount
        assertEquals(2, pages)
    }

    // ---- the round trip -----------------------------------------------------

    @Test
    fun `text written into a PDF can be read back out of it`() {
        val extracted = PdfTextExtractor().extract(write(sample))
        val text = extracted.pages.joinToString("\n") { page ->
            page.blocks.filterIsInstance<DocBlock.Text>()
                .joinToString("\n") { block -> block.runs.joinToString("") { it.text } }
        }

        assertTrue(text, text.contains("Quarterly Report"))
        assertTrue(text, text.contains("Summary"))
        assertTrue(text, text.contains("every region"))
        assertTrue(text, text.contains("North America led the way"))
        assertTrue(text, text.contains("The second half looks similar to the first."))
    }

    @Test
    fun `a wrapped paragraph comes back as one paragraph, not as its lines`() {
        val sentence = "The quick brown fox jumps over the lazy dog and keeps running " +
            "well past the right hand margin of the page so that this paragraph must " +
            "be broken across at least three separate lines when it is laid out."
        val document = RichDocument(blocks = listOf(DocBlock.Text(listOf(TextRun(sentence)))))

        val blocks = PdfTextExtractor().extract(write(document)).pages
            .flatMap { it.blocks }
            .filterIsInstance<DocBlock.Text>()

        assertEquals("the lines were not rejoined", 1, blocks.size)
        val recovered = blocks[0].runs.joinToString("") { it.text }
        assertEquals(sentence, recovered)
    }

    @Test
    fun `headings are recognised again by how they were set`() {
        val blocks = PdfTextExtractor().extract(write(sample)).pages
            .flatMap { it.blocks }
            .filterIsInstance<DocBlock.Text>()

        val title = blocks.first { it.runs.any { run -> run.text.contains("Quarterly Report") } }
        val summary = blocks.first { it.runs.any { run -> run.text.contains("Summary") } }
        val body = blocks.first { it.runs.any { run -> run.text.contains("Revenue rose") } }

        assertTrue("the title was not recovered as a heading", title.style.isHeading)
        assertTrue("the heading was not recovered", summary.style.isHeading)
        assertEquals("body copy was promoted", ParagraphStyle.BODY, body.style)
    }

    @Test
    fun `a bulleted list survives the round trip as a list`() {
        val blocks = PdfTextExtractor().extract(write(sample)).pages
            .flatMap { it.blocks }
            .filterIsInstance<DocBlock.Text>()

        val bullet = blocks.firstOrNull { it.runs.any { run -> run.text.contains("North America") } }
        assertNotNull(bullet)
        assertEquals(ParagraphStyle.BULLET, bullet!!.style)
        assertTrue(
            "the bullet character was left in the text",
            bullet.runs.none { it.text.contains("•") },
        )
    }

    @Test
    fun `characters outside ASCII survive, which is what ToUnicode is for`() {
        val document = RichDocument(
            blocks = listOf(DocBlock.Text(listOf(TextRun("café naïve — “quoted” £5 ½")))),
        )
        val text = PdfTextExtractor().extract(write(document)).pages
            .flatMap { it.blocks }
            .filterIsInstance<DocBlock.Text>()
            .joinToString("") { block -> block.runs.joinToString("") { it.text } }

        assertEquals("café naïve — “quoted” £5 ½", text)
    }

    // ---- the image-only case ------------------------------------------------

    @Test
    fun `a scanned PDF is reported as having no text rather than guessed at`() {
        // Exactly what this app's own scan export produces: one JPEG per page.
        val out = ByteArrayOutputStream()
        val writer = JpegPdfWriter(out, 1)
        writer.writeHeader()
        writer.writePage(
            595, 842,
            ByteArray(128) { (it * 5 and 0xFF).toByte() }, 800, 1000,
            PointRect(0f, 0f, 595f, 842f),
        )
        writer.finish()

        val extracted = PdfTextExtractor().extract(out.toByteArray())
        assertEquals(1, extracted.pageCount)
        assertTrue("a page of pixels should not report text", !extracted.hasAnyText)
        assertEquals(0, extracted.pagesWithText)
    }

    @Test
    fun `a file that is not a PDF yields no pages instead of throwing`() {
        val extracted = PdfTextExtractor().extract("this is not a pdf at all".toByteArray())
        assertEquals(0, extracted.pageCount)
    }

    // ---- reading order in real files ---------------------------------------

    /**
     * A PDF whose glyphs are drawn in reading order but *positioned* out of it.
     *
     * This is not hypothetical: it came from a real resume, where the hyphen of
     * "Channel-Partner" is placed 0.4pt to the left of the "l" it follows, and
     * an explicit space glyph is drawn part-way inside the "o" of "Cursor".
     * Ordering purely by position turns those into "Channe-lPartner" and
     * "Curso r", so both cases are pinned here.
     */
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

    private fun textOf(pdf: ByteArray): String = PdfTextExtractor().extract(pdf).pages
        .flatMap { it.blocks }
        .filterIsInstance<DocBlock.Text>()
        .joinToString(" ") { block -> block.runs.joinToString("") { it.text } }

    @Test
    fun `a glyph positioned before the one it follows keeps its written order`() {
        fun at(x: String, text: String) = "BT /F1 10 Tf 1 0 0 1 $x 700 Tm ($text) Tj ET\n"
        // The hyphen sits 0.4pt to the left of the "l", but is drawn after it.
        val pdf = handBuiltPdf(
            at("100", "Channe") + at("127.5", "l") + at("127.1", "-") + at("130.4", "Partner"),
        )
        assertEquals("Channel-Partner", textOf(pdf).trim())
    }

    @Test
    fun `a space drawn inside the previous letter does not split the word`() {
        fun at(x: String, text: String) = "BT /F1 10 Tf 1 0 0 1 $x 700 Tm ($text) Tj ET\n"
        val pdf = handBuiltPdf(at("100", "Curso") + at("121.0", " ") + at("122.4", "r"))
        assertEquals("Cursor", textOf(pdf).trim())
    }

    @Test
    fun `a genuine word gap still becomes a space`() {
        fun at(x: String, text: String) = "BT /F1 10 Tf 1 0 0 1 $x 700 Tm ($text) Tj ET\n"
        // "Sarvam" ends near 130; "Voice" starts a clear space later.
        val pdf = handBuiltPdf(at("100", "Sarvam") + at("140", "Voice"))
        assertEquals("Sarvam Voice", textOf(pdf).trim())
    }
}
