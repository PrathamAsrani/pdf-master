package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.EditRect
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * How much room a replacement gets.
 *
 * The numbers here are taken from a real assessment notice: a four-column
 * table of dates at 8pt, columns starting at 60, 173, 302 and 430 points
 * across a 595pt page. Before this rule, replacing the second date claimed
 * every point out to the right margin — 398 of them, across two neighbouring
 * cells — and the box the user saw covered most of the row.
 */
class PageTextLayoutTest {

    private fun run(left: Float, top: Float, width: Float, text: String = "14/07/2026") =
        PageTextRun(
            text = text,
            rect = EditRect(left = left, top = top, width = width, height = 8f),
            sizePt = 8f,
            colorArgb = 0xFF000000.toInt(),
            bold = false,
            italic = false,
        )

    private val row = listOf(
        run(60f, 314f, 28f, "ITR3"),
        run(173f, 314f, 43f),
        run(302f, 314f, 43f, "20/09/2026"),
        run(430f, 314f, 43f, "31/08/2026"),
    )

    @Test
    fun `a cell stops at the next cell on its line`() {
        val room = roomToTheRight(row[1], row, pageWidthPt = 595f, marginPt = 24f, gapPt = 4f)
        assertEquals("302 less the gap, from 173", 125f, room, 0.01f)
    }

    @Test
    fun `the last cell on a line runs to the margin`() {
        val room = roomToTheRight(row[3], row, pageWidthPt = 595f, marginPt = 24f, gapPt = 4f)
        assertEquals(141f, room, 0.01f)
    }

    @Test
    fun `a run on its own line is not fenced in by one on another line`() {
        val below = run(200f, 352f, 43f, "31/08/2026")
        val room = roomToTheRight(row[1], row.take(2) + below, pageWidthPt = 595f, marginPt = 24f, gapPt = 4f)
        assertEquals("nothing beside it, so out to the margin", 398f, room, 0.01f)
    }

    @Test
    fun `a replacement is never given less room than the words already there`() {
        // A neighbour so close that the gap would eat into the run itself.
        val crowded = listOf(run(100f, 20f, 200f), run(302f, 20f, 40f, "x"))
        val room = roomToTheRight(crowded[0], crowded, pageWidthPt = 595f, marginPt = 24f, gapPt = 4f)
        assertEquals("the run's own width is the floor", 200f, room, 0.01f)
    }

    @Test
    fun `a neighbour drawn overlapping this run is not a column boundary`() {
        // Real files draw pieces that start inside the previous one. Treating
        // that as the next column would clamp the box to nothing.
        val overlapping = listOf(run(173f, 314f, 43f), run(180f, 314f, 20f, "over"))
        val room = roomToTheRight(overlapping[0], overlapping, pageWidthPt = 595f, marginPt = 24f, gapPt = 4f)
        assertEquals("out to the margin, as if it were alone", 398f, room, 0.01f)
    }
}
