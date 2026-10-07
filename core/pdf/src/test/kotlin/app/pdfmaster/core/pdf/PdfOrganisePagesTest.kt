package app.pdfmaster.core.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Organize PDF: turning pages, adding blank ones, and the sizes a blank page
 * borrows. Checked by parsing the result back, as the merge tests are.
 */
class PdfOrganisePagesTest {

    private val organiser = PdfOrganiser()
    private val plain = requireNotNull(javaClass.getResourceAsStream("/protected/plain.pdf")).use { it.readBytes() }

    private fun rotationOf(pdf: ByteArray, index: Int): Int? {
        val graph = PdfObjectGraph.parse(pdf)
        return graph.number(graph.pages()[index]["Rotate"])?.toInt()
    }

    private fun textOf(pdf: ByteArray, index: Int): String =
        PdfTextExtractor().extract(pdf).pages[index].blocks.joinToString(" ") { it.toString() }

    @Test
    fun `turning a page sets its rotation and leaves its text alone`() {
        val out = organiser.merge(listOf(plain), listOf(SourcePage(0, 0, quarterTurns = 1)))
        assertEquals(90, rotationOf(out, 0))
        assertTrue(textOf(out, 0).contains("Quarterly report page one"))
    }

    @Test
    fun `turns add up and wrap round`() {
        val out = organiser.merge(
            listOf(plain),
            listOf(
                SourcePage(0, 0, quarterTurns = 2),
                SourcePage(0, 0, quarterTurns = 3),
                SourcePage(0, 0, quarterTurns = -1),
                SourcePage(0, 0, quarterTurns = 5),
            ),
        )
        assertEquals(180, rotationOf(out, 0))
        assertEquals(270, rotationOf(out, 1))
        assertEquals(270, rotationOf(out, 2))
        assertEquals(90, rotationOf(out, 3))
    }

    @Test
    fun `an unturned page keeps exactly the rotation it came with`() {
        val out = organiser.merge(listOf(plain), listOf(SourcePage(0, 0), SourcePage(0, 0, quarterTurns = 4)))
        assertEquals(rotationOf(plain, 0), rotationOf(out, 0))
        assertEquals(rotationOf(plain, 0), rotationOf(out, 1))
        val bare = organiser.merge(listOf(blankOnly()), listOf(SourcePage(0, 0)))
        assertNull("no rotation is invented for a page that had none", rotationOf(bare, 0))
    }

    private fun blankOnly() = organiser.merge(emptyList(), listOf(BlankPage(100f, 100f)))

    @Test
    fun `a turn is added to the rotation the page already had`() {
        val turned = organiser.merge(listOf(plain), listOf(SourcePage(0, 0, quarterTurns = 1)))
        val again = organiser.merge(listOf(turned), listOf(SourcePage(0, 0, quarterTurns = 1)))
        assertEquals(180, rotationOf(again, 0))
    }

    @Test
    fun `an inherited rotation is added to, not replaced`() {
        val out = organiser.merge(listOf(inheritedRotationPdf()), listOf(SourcePage(0, 0, quarterTurns = 1)))
        assertEquals(0, rotationOf(out, 0))
    }

    @Test
    fun `rotation normalises odd values to a quarter turn`() {
        assertEquals(0, PdfPageAssembler.normalisedRotation(360))
        assertEquals(270, PdfPageAssembler.normalisedRotation(-90))
        assertEquals(90, PdfPageAssembler.normalisedRotation(450))
        assertEquals(0, PdfPageAssembler.normalisedRotation(45))
    }

    @Test
    fun `a blank page is inserted between real ones at the size asked`() {
        val out = organiser.merge(
            listOf(plain),
            listOf(SourcePage(0, 0), BlankPage(300f, 500f), SourcePage(0, 1)),
        )
        val graph = PdfObjectGraph.parse(out)
        assertEquals(3, graph.pages().size)
        assertEquals(PageSizePt(300f, 500f), organiser.pageSizes(out)[1])
        val blank = PdfTextExtractor().extract(out).pages[1]
        assertTrue("a blank page has nothing on it", blank.blocks.isEmpty())
        assertTrue(textOf(out, 0).contains("Quarterly report page one"))
        assertTrue(textOf(out, 2).contains("Second page is confidential"))
    }

    @Test
    fun `a document of nothing but blank pages needs no source`() {
        val out = organiser.merge(emptyList(), listOf(BlankPage(595f, 842f), BlankPage(842f, 595f)))
        assertEquals(listOf(PageSizePt(595f, 842f), PageSizePt(842f, 595f)), organiser.pageSizes(out))
    }

    @Test
    fun `a turned blank page swaps width and height`() {
        assertEquals(BlankPage(842f, 595f), BlankPage(595f, 842f).turned(1))
        assertEquals(BlankPage(595f, 842f), BlankPage(595f, 842f).turned(2))
        assertEquals(BlankPage(842f, 595f), BlankPage(595f, 842f).turned(-1))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a blank page must have a size`() {
        BlankPage(0f, 100f)
    }

    @Test
    fun `page sizes are read as a reader shows them`() {
        val sizes = organiser.pageSizes(plain)
        assertEquals(2, sizes.size)
        val turned = organiser.merge(listOf(plain), listOf(SourcePage(0, 0, quarterTurns = 1)))
        val (w, h) = sizes[0]
        assertEquals(PageSizePt(h, w), organiser.pageSizes(turned)[0])
    }

    @Test
    fun `a size kept on the page tree is found`() {
        assertEquals(listOf(PageSizePt(400f, 200f)), organiser.pageSizes(inheritedRotationPdf()))
    }

    @Test
    fun `a file that is not a PDF has no page sizes rather than an error`() {
        assertTrue(organiser.pageSizes("not a pdf".toByteArray()).isEmpty())
    }

    @Test
    fun `reordering, deleting, turning and inserting in one pass keeps exactly the pages listed`() {
        val out = organiser.merge(
            listOf(plain),
            listOf(
                SourcePage(0, 1, quarterTurns = 1),
                BlankPage(612f, 792f),
                SourcePage(0, 1),
            ),
        )
        assertEquals(3, PdfObjectGraph.parse(out).pages().size)
        assertFalse(
            "page one was deleted and must not survive anywhere",
            String(out, Charsets.ISO_8859_1).contains("Quarterly report page one"),
        )
        assertEquals(90, rotationOf(out, 0))
    }

    /** One 200x400 page whose /Rotate 270 and box live on the tree node. */
    private fun inheritedRotationPdf(): ByteArray {
        val body = StringBuilder()
        body.append("%PDF-1.4\n")
        body.append("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        body.append("2 0 obj\n<< /Type /Pages /Count 1 /Kids [3 0 R] /MediaBox [0 0 200 400] /Rotate 270 >>\nendobj\n")
        body.append("3 0 obj\n<< /Type /Page /Parent 2 0 R /Resources << >> >>\nendobj\n")
        body.append("trailer\n<< /Size 4 /Root 1 0 R >>\n%%EOF\n")
        return body.toString().toByteArray(Charsets.ISO_8859_1)
    }
}
