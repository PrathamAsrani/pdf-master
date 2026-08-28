package app.pdfmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ReorderTest {

    private val pages = listOf("a", "b", "c", "d")

    @Test
    fun `moving forward shifts the pages between`() {
        assertEquals(listOf("b", "c", "a", "d"), pages.moveItem(0, 2))
    }

    @Test
    fun `moving backward shifts the pages between`() {
        assertEquals(listOf("a", "d", "b", "c"), pages.moveItem(3, 1))
    }

    @Test
    fun `a drag that does not move anything leaves the list identical`() {
        assertEquals(pages, pages.moveItem(2, 2))
    }

    @Test
    fun `out of range indices clamp instead of losing a page`() {
        assertEquals(pages.size, pages.moveItem(-5, 99).size)
        assertEquals(pages.toSet(), pages.moveItem(-5, 99).toSet())
    }

    @Test
    fun `no reorder ever drops or duplicates a page`() {
        for (from in -1..pages.size) {
            for (to in -1..pages.size) {
                val moved = pages.moveItem(from, to)
                assertEquals("from=$from to=$to", pages.sorted(), moved.sorted())
            }
        }
    }

    @Test
    fun `an empty list survives a drag`() {
        assertEquals(emptyList<String>(), emptyList<String>().moveItem(0, 1))
    }
}
