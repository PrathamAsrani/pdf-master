package app.pdfmaster.feature.sheet

import app.pdfmaster.core.model.Cell
import app.pdfmaster.core.model.CellRange
import app.pdfmaster.core.model.SheetLayout
import app.pdfmaster.core.model.Worksheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The geometry the sheet grid draws and hit-tests with. */
class SheetGeometryTest {

    private fun sheet(rows: Int, columns: Int, layout: SheetLayout = SheetLayout()) =
        Worksheet(rows = List(rows) { List(columns) { Cell.of("x") } }, layout = layout)

    @Test
    fun `Excel widths and heights convert to dp`() {
        assertEquals(64f, SheetGeometry.charsToDp(8.43f))
        assertEquals(12f, SheetGeometry.charsToDp(1f))
        assertEquals(0f, SheetGeometry.charsToDp(0f))
        assertEquals(20f, SheetGeometry.pointsToDp(15f))
    }

    @Test
    fun `default sizes stack up into offsets`() {
        val g = SheetGeometry(sheet(3, 2))
        assertEquals(3, g.rowCount)
        assertEquals(2, g.columnCount)
        assertEquals(0f, g.rowTop(0))
        assertEquals(40f, g.rowTop(2))
        assertEquals(60f, g.height)
        assertEquals(128f, g.width)
        assertEquals(64f, g.columnLeft(1))
    }

    @Test
    fun `custom widths and heights are used where given`() {
        val g = SheetGeometry(sheet(2, 2, SheetLayout(columnWidths = mapOf(1 to 20f), rowHeights = mapOf(0 to 30f))))
        assertEquals(145f, g.columnWidth(1))
        assertEquals(40f, g.rowHeight(0))
        assertEquals(20f, g.rowHeight(1))
    }

    @Test
    fun `hidden rows and columns take no space`() {
        val g = SheetGeometry(sheet(3, 3, SheetLayout(hiddenRows = setOf(1), hiddenColumns = setOf(0))))
        assertEquals(0f, g.rowHeight(1))
        assertEquals(0f, g.columnWidth(0))
        assertEquals(40f, g.height)
        assertEquals(128f, g.width)
    }

    @Test
    fun `finding the cell under a point`() {
        val g = SheetGeometry(sheet(5, 5))
        assertEquals(0, g.rowAt(0f))
        assertEquals(0, g.rowAt(19.9f))
        assertEquals(1, g.rowAt(20f))
        assertEquals(4, g.rowAt(10_000f))
        assertEquals(0, g.rowAt(-5f))
        assertEquals(2, g.columnAt(130f))
    }

    @Test
    fun `a hidden row is never the row under a point`() {
        val g = SheetGeometry(sheet(3, 1, SheetLayout(hiddenRows = setOf(1))))
        assertEquals(2, g.rowAt(20f))
    }

    @Test
    fun `merges are found by their anchor and by the cells they cover`() {
        val merge = CellRange(0, 0, 1, 2)
        val g = SheetGeometry(sheet(3, 3, SheetLayout(merges = listOf(merge))))
        assertEquals(merge, g.mergeAnchoredAt(0, 0))
        assertNull(g.mergeAnchoredAt(0, 1))
        assertEquals(merge, g.mergeCovering(1, 2))
        assertNull(g.mergeCovering(0, 0))
        assertNull(g.mergeCovering(2, 0))
    }

    @Test
    fun `the sheet extends to cover frozen panes and merges past the data`() {
        val g = SheetGeometry(sheet(1, 1, SheetLayout(frozenRows = 3, merges = listOf(CellRange(0, 0, 0, 5)))))
        assertEquals(3, g.rowCount)
        assertEquals(6, g.columnCount)
    }

    @Test
    fun `an empty sheet has no size and does not crash a lookup`() {
        val g = SheetGeometry(Worksheet())
        assertEquals(0f, g.width)
        assertEquals(0, g.rowAt(50f))
    }

    @Test
    fun `columns are named as Excel names them`() {
        assertEquals("A", SheetGeometry.columnName(0))
        assertEquals("Z", SheetGeometry.columnName(25))
        assertEquals("AA", SheetGeometry.columnName(26))
        assertEquals("AZ", SheetGeometry.columnName(51))
        assertEquals("BA", SheetGeometry.columnName(52))
        assertEquals("XFD", SheetGeometry.columnName(16_383))
    }

    @Test
    fun `a large sheet is built quickly`() {
        val start = System.nanoTime()
        val g = SheetGeometry(Worksheet(rows = List(100_000) { listOf(Cell.of("1")) }))
        assertEquals(99_999, g.rowAt(g.height - 1))
        assert((System.nanoTime() - start) / 1_000_000 < 2_000)
    }

    @Test
    fun `a row with wrapped text and no height grows to fit it`() {
        val long = Cell(text = "x".repeat(40), style = app.pdfmaster.core.model.CellStyle(wrap = true))
        // 40 characters in an 8.43-character column: four or five lines.
        val h = SheetGeometry.autofit(listOf(long), 15f, emptyMap(), 8.43f)
        assert(h in 60f..75f) { "got $h" }
        assertEquals(15f, SheetGeometry.autofit(listOf(Cell(text = "x".repeat(40))), 15f, emptyMap(), 8.43f))
        assertEquals(30f, SheetGeometry.autofit(listOf(Cell(text = "a\nb", style = app.pdfmaster.core.model.CellStyle(wrap = true))), 15f, emptyMap(), 8.43f))
        assertEquals(15f, SheetGeometry.autofit(null, 15f, emptyMap(), 8.43f))
    }

    @Test
    fun `a row with large type grows to fit the type`() {
        val big = Cell(text = "Title", style = app.pdfmaster.core.model.CellStyle(sizePt = 22f))
        assertEquals(30f, SheetGeometry.autofit(listOf(big), 15f, emptyMap(), 8.43f), 0.01f)
    }

    @Test
    fun `an explicit row height wins over the fit`() {
        val long = Cell(text = "x".repeat(200), style = app.pdfmaster.core.model.CellStyle(wrap = true))
        val g = SheetGeometry(Worksheet(rows = listOf(listOf(long)), layout = SheetLayout(rowHeights = mapOf(0 to 15f))))
        assertEquals(20f, g.rowHeight(0))
        val fitted = SheetGeometry(Worksheet(rows = listOf(listOf(long))))
        assert(fitted.rowHeight(0) > 100f)
    }
}
