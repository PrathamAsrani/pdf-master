package app.pdfmaster.core.pdf

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The file this writer produces is read by other people's software, so the parts
 * a reader depends on are checked byte for byte: the xref offsets it seeks by,
 * the JPEG bytes it hands to a decoder, and the absence of anything that could
 * put text on a page.
 */
class JpegPdfWriterTest {

    /** Not a real JPEG — the writer copies bytes through and never decodes them. */
    private val jpeg = ByteArray(64) { (it * 7 and 0xFF).toByte() }

    private fun write(pages: Int, block: (JpegPdfWriter) -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        val writer = JpegPdfWriter(out, pages)
        writer.writeHeader()
        block(writer)
        writer.finish()
        return out.toByteArray()
    }

    private fun onePage(): ByteArray = write(1) {
        it.writePage(595, 842, jpeg, 800, 1000, PointRect(20f, 30f, 575f, 812f))
    }

    private fun ByteArray.text() = String(this, Charsets.ISO_8859_1)

    @Test
    fun `a one page file has the structure a reader expects`() {
        val text = onePage().text()

        assertTrue(text.startsWith("%PDF-1.4"))
        assertTrue(text.endsWith("%%EOF\n"))
        assertTrue(text.contains("/Type /Catalog"))
        assertTrue(text.contains("/Type /Pages /Count 1 /Kids [3 0 R]"))
        assertTrue(text.contains("/Type /Page /Parent 2 0 R /MediaBox [0 0 595 842]"))
        assertTrue(text.contains("/Filter /DCTDecode /Length ${jpeg.size}"))
    }

    @Test
    fun `the image is embedded whole, not re-encoded`() {
        val bytes = onePage()
        val text = bytes.text()
        // ISO-8859-1 is byte for byte, so a string index here is a file offset.
        // Anchored on the image dictionary: "endstream" ends in "stream" too.
        val dictionary = text.indexOf("/Filter /DCTDecode")
        val start = text.indexOf("stream\n", dictionary) + "stream\n".length
        val embedded = bytes.copyOfRange(start, start + jpeg.size)
        assertTrue("the JPEG came back changed", jpeg.contentEquals(embedded))
    }

    @Test
    fun `every xref offset points at the object it claims`() {
        val bytes = onePage()
        val text = bytes.text()

        val startxref = text.substringAfterLast("startxref\n").substringBefore("\n").trim().toInt()
        assertEquals("xref", text.substring(startxref, startxref + 4))

        // 5 objects for one page: catalog, page tree, page, contents, image.
        val entries = Regex("""(\d{10}) 00000 n """).findAll(text).toList()
        assertEquals(5, entries.size)
        entries.forEachIndexed { index, match ->
            val offset = match.groupValues[1].toInt()
            val header = "${index + 1} 0 obj"
            assertEquals(
                "object ${index + 1} is not where the xref says",
                header,
                text.substring(offset, offset + header.length),
            )
        }
    }

    @Test
    fun `the page rectangle is flipped into PDF space`() {
        val text = onePage().text()
        // Top-left origin 20,30 to 575,812 on an 842pt sheet: 555 wide, 782 tall,
        // sitting 30pt up from the bottom edge.
        assertTrue(text, text.contains("555 0 0 782 20 30 cm"))
    }

    @Test
    fun `nothing in the file can put text on a page`() {
        val text = onePage().text()
        assertTrue("a font resource appeared", !text.contains("/Font"))
        assertTrue("a text block appeared", !Regex("""\bBT\b""").containsMatchIn(text))
        assertTrue("a text-showing operator appeared", !Regex("""\bTj\b|\bTJ\b""").containsMatchIn(text))
    }

    @Test
    fun `pages after the first get their own objects`() {
        val text = write(3) { writer ->
            repeat(3) {
                writer.writePage(595, 842, jpeg, 800, 1000, PointRect(0f, 0f, 595f, 842f))
            }
        }.text()

        assertTrue(text.contains("/Count 3 /Kids [3 0 R 6 0 R 9 0 R]"))
        assertTrue(text.contains("/XObject << /Im0 5 0 R >>"))
        assertTrue(text.contains("/XObject << /Im0 8 0 R >>"))
        assertTrue(text.contains("/XObject << /Im0 11 0 R >>"))
        assertEquals(11, Regex("""(\d{10}) 00000 n """).findAll(text).count())
    }

    @Test(expected = IllegalStateException::class)
    fun `a file short of the pages it declared is refused rather than written`() {
        write(2) { it.writePage(595, 842, jpeg, 800, 1000, PointRect(0f, 0f, 595f, 842f)) }
    }
}
