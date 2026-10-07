package app.pdfmaster.feature.organise

import app.pdfmaster.core.data.MergePage
import app.pdfmaster.core.data.MergeSource
import app.pdfmaster.core.pdf.PageSizePt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrganiseEditsTest {

    private val portrait = PageSizePt(595f, 842f)
    private val landscape = PageSizePt(842f, 595f)
    private val source = MergeSource("file:///a.pdf", "a.pdf", 4, listOf(portrait, portrait, landscape, portrait))
    private val pages = (0 until 4).map { MergePage(source = 0, pageIndex = it, id = "p$it") }

    private fun ids(list: List<MergePage>) = list.map { it.id }

    @Test
    fun `new pages go after the last selected page, or at the end`() {
        assertEquals(4, OrganiseEdits.insertionIndex(pages, emptySet()))
        assertEquals(2, OrganiseEdits.insertionIndex(pages, setOf("p1")))
        assertEquals(4, OrganiseEdits.insertionIndex(pages, setOf("p0", "p3")))
        assertEquals(1, OrganiseEdits.insertionIndex(pages, setOf("p0", "gone")))
    }

    @Test
    fun `moving keeps every page`() {
        val moved = OrganiseEdits.move(pages, 0, 3)
        assertEquals(listOf("p1", "p2", "p3", "p0"), ids(moved))
        assertEquals(pages.toSet(), OrganiseEdits.move(pages, -3, 99).toSet())
    }

    @Test
    fun `rotating turns only the selected pages and wraps`() {
        val once = OrganiseEdits.rotate(pages, setOf("p1"), 1)
        assertEquals(listOf(0, 1, 0, 0), once.map { it.quarterTurns })
        val back = OrganiseEdits.rotate(once, setOf("p1", "p2"), -1)
        assertEquals(listOf(0, 0, 3, 0), back.map { it.quarterTurns })
        val full = (1..4).fold(pages) { acc, _ -> OrganiseEdits.rotate(acc, setOf("p0"), 1) }
        assertEquals(0, full[0].quarterTurns)
    }

    @Test
    fun `deleting removes exactly the selected pages`() {
        assertEquals(listOf("p0", "p3"), ids(OrganiseEdits.delete(pages, setOf("p1", "p2"))!!))
        assertEquals(ids(pages), ids(OrganiseEdits.delete(pages, emptySet())!!))
    }

    @Test
    fun `deleting every page is refused`() {
        assertNull(OrganiseEdits.delete(pages, pages.map { it.id }.toSet()))
    }

    @Test
    fun `duplicating puts a copy straight after each selected page`() {
        val turned = OrganiseEdits.rotate(pages, setOf("p1"), 1)
        val out = OrganiseEdits.duplicate(turned, setOf("p1", "p3"))
        assertEquals(6, out.size)
        assertEquals(listOf(0, 1, 1, 2, 3, 3), out.map { it.pageIndex })
        assertEquals("the copy is turned like its original", 1, out[2].quarterTurns)
        assertEquals("copies get their own identity", 6, out.map { it.id }.distinct().size)
    }

    @Test
    fun `a blank page takes the size of the page before it`() {
        val out = OrganiseEdits.insertBlank(pages, listOf(source), 3)
        assertTrue(out[3].isBlank)
        assertEquals(landscape, out[3].blank)
        assertEquals(5, out.size)
    }

    @Test
    fun `a blank page after a turned page is turned too`() {
        val turned = OrganiseEdits.rotate(pages, setOf("p0"), 1)
        val out = OrganiseEdits.insertBlank(turned, listOf(source), 1)
        assertEquals(landscape, out[1].blank)
    }

    @Test
    fun `a blank page at the start borrows from the page after, and from nothing is A4`() {
        assertEquals(portrait, OrganiseEdits.insertBlank(pages, listOf(source), 0)[0].blank)
        assertEquals(OrganiseEdits.A4, OrganiseEdits.insertBlank(emptyList(), emptyList(), 0)[0].blank)
        // A source with no sizes known still gets a page.
        val unknown = MergeSource("u", "u", 1)
        val out = OrganiseEdits.insertBlank(listOf(MergePage(0, 0)), listOf(unknown), 1)
        assertEquals(OrganiseEdits.A4, out[1].blank)
    }

    @Test
    fun `an added document is inserted whole, in order, at the insertion point`() {
        val other = MergeSource("b", "b.pdf", 3)
        val out = OrganiseEdits.insertSource(pages, 1, other, 2)
        assertEquals(7, out.size)
        assertEquals(listOf(0, 0, 1, 1, 1, 0, 0), out.map { it.source })
        assertEquals(listOf(0, 1, 0, 1, 2, 2, 3), out.map { it.pageIndex })
    }

    @Test
    fun `reverse and duplex keep every page`() {
        assertEquals(listOf("p3", "p2", "p1", "p0"), ids(OrganiseEdits.reverse(pages)))
        // Scanned as fronts 1,3 then backs 4,2.
        assertEquals(listOf("p0", "p3", "p1", "p2"), ids(OrganiseEdits.duplex(pages)))
        assertEquals(pages.toSet(), OrganiseEdits.duplex(pages).toSet())
    }

    @Test
    fun `nothing has changed until the order, a turn or the page set has`() {
        assertFalse(OrganiseEdits.changed(pages, pages))
        assertTrue(OrganiseEdits.changed(OrganiseEdits.move(pages, 0, 1), pages))
        assertTrue(OrganiseEdits.changed(OrganiseEdits.rotate(pages, setOf("p0"), 1), pages))
        assertFalse(OrganiseEdits.changed(OrganiseEdits.rotate(pages, setOf("p0"), 4), pages))
        assertTrue(OrganiseEdits.changed(OrganiseEdits.delete(pages, setOf("p0"))!!, pages))
        assertTrue(OrganiseEdits.changed(OrganiseEdits.insertBlank(pages, listOf(source), 4), pages))
    }

    @Test
    fun `shown size follows rotation`() {
        assertEquals(landscape, OrganiseEdits.shownSize(pages[2], listOf(source)))
        assertEquals(portrait, OrganiseEdits.shownSize(pages[2].copy(quarterTurns = 1), listOf(source)))
        assertNull(OrganiseEdits.shownSize(MergePage(5, 0), listOf(source)))
    }
}
