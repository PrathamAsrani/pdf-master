package app.pdfmaster.feature.sheet

import app.pdfmaster.core.model.Cell
import app.pdfmaster.core.model.CellStyle
import app.pdfmaster.core.model.HorizontalAlign
import org.junit.Assert.assertEquals
import org.junit.Test

class CellPresentationTest {

    private fun text(t: String, align: HorizontalAlign = HorizontalAlign.GENERAL, wrap: Boolean = false) =
        Cell(text = t, style = CellStyle(horizontal = align, wrap = wrap))

    private val empty = Cell.EMPTY

    @Test
    fun `general alignment puts numbers right, text left, booleans and errors centre`() {
        assertEquals(HorizontalAlign.RIGHT, CellPresentation.alignment(Cell.of("1,234")))
        assertEquals(HorizontalAlign.LEFT, CellPresentation.alignment(text("North")))
        assertEquals(HorizontalAlign.CENTER, CellPresentation.alignment(text("TRUE")))
        assertEquals(HorizontalAlign.CENTER, CellPresentation.alignment(text("#DIV/0!")))
        assertEquals(HorizontalAlign.RIGHT, CellPresentation.alignment(text("14/07/2026")))
        assertEquals(HorizontalAlign.RIGHT, CellPresentation.alignment(text("12:30 PM")))
        assertEquals(HorizontalAlign.LEFT, CellPresentation.alignment(text("#hashtag")))
        assertEquals(HorizontalAlign.LEFT, CellPresentation.alignment(text("3 apples")))
    }

    @Test
    fun `an explicit alignment wins`() {
        assertEquals(HorizontalAlign.CENTER, CellPresentation.alignment(Cell(text = "1", number = 1.0, style = CellStyle(horizontal = HorizontalAlign.CENTER))))
        assertEquals(HorizontalAlign.RIGHT, CellPresentation.alignment(text("x", HorizontalAlign.RIGHT)))
    }

    @Test
    fun `left text spills right over empty cells and stops at the next value`() {
        val row = listOf(text("A long heading"), empty, empty, text("x"), empty)
        assertEquals(0..2, CellPresentation.spill(row, 0, 5, { false }))
    }

    @Test
    fun `right aligned text spills left, centred text both ways`() {
        val row = listOf(empty, empty, text("right", HorizontalAlign.RIGHT), empty)
        assertEquals(0..2, CellPresentation.spill(row, 2, 4, { false }))
        val centred = listOf(empty, text("mid", HorizontalAlign.CENTER), empty)
        assertEquals(0..2, CellPresentation.spill(centred, 1, 3, { false }))
    }

    @Test
    fun `spilling stops at merges, the sheet edge and the limit`() {
        val row = listOf(text("A long heading"), empty, empty, empty)
        assertEquals(0..1, CellPresentation.spill(row, 0, 4, { it == 2 }))
        assertEquals(0..3, CellPresentation.spill(row, 0, 4, { false }))
        assertEquals(0..2, CellPresentation.spill(row, 0, 4, { false }, limit = 2))
        // Past the end of a ragged row counts as empty, up to the sheet's width.
        assertEquals(0..5, CellPresentation.spill(listOf(text("abc")), 0, 6, { false }))
    }

    @Test
    fun `numbers, wrapped text and empty cells never spill`() {
        assertEquals(0..0, CellPresentation.spill(listOf(Cell.of("123456"), empty), 0, 2, { false }))
        assertEquals(0..0, CellPresentation.spill(listOf(text("wrap me", wrap = true), empty), 0, 2, { false }))
        assertEquals(0..0, CellPresentation.spill(listOf(empty, empty), 0, 2, { false }))
        assertEquals(5..5, CellPresentation.spill(listOf(empty), 5, 6, { false }))
    }

    @Test
    fun `a number that does not fit becomes hashes`() {
        assertEquals("1,234", CellPresentation.fitNumber("1,234", fits = true, hashesThatFit = 3))
        assertEquals("###", CellPresentation.fitNumber("1,234,567", fits = false, hashesThatFit = 3))
        assertEquals("#", CellPresentation.fitNumber("9", fits = false, hashesThatFit = 0))
    }

    @Test
    fun `dates are numbers underneath - right aligned, never spilling, hashed when too wide`() {
        val date = Cell(text = "30-Jun-26", isDateTime = true)
        assertEquals(HorizontalAlign.RIGHT, CellPresentation.alignment(date))
        assertEquals(true, CellPresentation.isNumeric(date))
        assertEquals(0..0, CellPresentation.spill(listOf(date, empty), 0, 2, { false }))
        assertEquals(true, CellPresentation.isNumeric(text("14/07/2026")))
        assertEquals(false, CellPresentation.isNumeric(text("Jun report")))
    }
}
