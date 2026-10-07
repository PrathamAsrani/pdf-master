package app.pdfmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** The list operations Organize PDF is built from. None may lose or invent a page. */
class OrganiseOrderTest {

    @Test
    fun `insert puts pages exactly where asked`() {
        val pages = listOf("a", "b", "c")
        assertEquals(listOf("x", "a", "b", "c"), pages.insertAt(0, listOf("x")))
        assertEquals(listOf("a", "x", "y", "b", "c"), pages.insertAt(1, listOf("x", "y")))
        assertEquals(listOf("a", "b", "c", "x"), pages.insertAt(3, listOf("x")))
    }

    @Test
    fun `an out of range insert clamps instead of throwing`() {
        val pages = listOf("a", "b")
        assertEquals(listOf("a", "b", "x"), pages.insertAt(99, listOf("x")))
        assertEquals(listOf("x", "a", "b"), pages.insertAt(-4, listOf("x")))
        assertEquals(listOf("x"), emptyList<String>().insertAt(5, listOf("x")))
        assertEquals(pages, pages.insertAt(1, emptyList()))
    }

    @Test
    fun `duplex interleave restores a two-pass double-sided scan`() {
        // Fronts 1 3 5, then the stack turned over: backs 6 4 2.
        assertEquals((1..6).toList(), listOf(1, 3, 5, 6, 4, 2).duplexInterleave())
    }

    @Test
    fun `duplex interleave with an odd page out puts it last`() {
        // Fronts 1 3 5 7, backs 6 4 2 — the last sheet had nothing on its back.
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7), listOf(1, 3, 5, 7, 6, 4, 2).duplexInterleave())
    }

    @Test
    fun `duplex interleave keeps every page once`() {
        for (n in 0..25) {
            val pages = (1..n).toList()
            val out = pages.duplexInterleave()
            assertEquals(n, out.size)
            assertEquals(pages.toSet(), out.toSet())
        }
    }
}
