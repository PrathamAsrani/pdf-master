package app.pdfmaster.core.model

import app.pdfmaster.core.model.PageSelection.Problem
import app.pdfmaster.core.model.PageSelection.Result
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What someone types in "Pages" for PDF to JPG. Every mistake is reported as
 * itself — nothing is clamped, swapped or dropped on their behalf.
 */
class PageSelectionTest {

    private fun valid(text: String, count: Int = 12) = (PageSelection.parse(text, count) as Result.Valid).pages
    private fun problem(text: String, count: Int = 12) = (PageSelection.parse(text, count) as Result.Invalid).problem

    @Test
    fun `single pages and ranges become zero-based indices in document order`() {
        assertEquals(listOf(0, 1, 2, 4, 7, 8, 9), valid("1-3, 5, 8-10"))
    }

    @Test
    fun `overlaps and repeats count once, and the order typed does not matter`() {
        assertEquals(listOf(1, 2, 3, 4), valid("5, 2-4, 3, 4-5"))
    }

    @Test
    fun `spaces, en dashes, em dashes and semicolons are all understood`() {
        assertEquals(listOf(0, 1, 2, 5, 6), valid(" 1 – 3 ; 6—7 "))
    }

    @Test
    fun `a range of one page is fine`() {
        assertEquals(listOf(3), valid("4-4"))
    }

    @Test
    fun `the last page is in range and the one after is not`() {
        assertEquals(listOf(11), valid("12"))
        assertEquals(Problem.PastTheEnd(13, 12), problem("13"))
        assertEquals(Problem.PastTheEnd(20, 12), problem("10-20"))
    }

    @Test
    fun `nothing typed is a problem, not every page`() {
        assertEquals(Problem.Empty, problem(""))
        assertEquals(Problem.Empty, problem(" , ,"))
    }

    @Test
    fun `page zero is reported as zero`() {
        assertEquals(Problem.Zero, problem("0"))
        assertEquals(Problem.Zero, problem("0-3"))
    }

    @Test
    fun `a backwards range is reported rather than swapped`() {
        assertEquals(Problem.Backwards(9, 4), problem("9-4"))
    }

    @Test
    fun `anything that is not a number or a range names the part at fault`() {
        assertEquals(Problem.NotANumber("abc"), problem("1, abc"))
        assertEquals(Problem.NotANumber("3-"), problem("3-"))
        assertEquals(Problem.NotANumber("-3"), problem("-3"))
        assertEquals(Problem.NotANumber("1-2-3"), problem("1-2-3"))
        assertEquals(Problem.NotANumber("2.5"), problem("2.5"))
    }
}
