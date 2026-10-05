package app.pdfmaster.core.office

import app.pdfmaster.core.model.CellRange
import app.pdfmaster.core.model.HorizontalAlign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A workbook written by openpyxl, not by hand: real styles, a real theme, the
 * XML a real tool emits. Everything the hand-built tests check one rule at a
 * time is checked here together, on a file someone could actually send.
 */
class RealWorkbookTest {

    private val book = XlsxReader().read(requireNotNull(javaClass.getResourceAsStream("/openpyxl-formatted.xlsx")))
    private val sales = book.sheets.first()
    /** A cell the file never wrote — an empty one past the end of its row — reads as empty. */
    private fun cell(ref: String) =
        sales.rows[XlsxSheetParser.rowOf(ref)!! - 1].getOrNull(XlsxSheetParser.columnOf(ref)!!) ?: app.pdfmaster.core.model.Cell.EMPTY

    @Test
    fun `sheets are listed without the hidden one, opening on the saved tab`() {
        assertEquals(listOf("Sales", "Time"), book.sheets.map { it.name })
        assertEquals(0, book.activeSheet)
    }

    @Test
    fun `the title is merged, large, bold and centred`() {
        assertEquals("Quarterly Sales Report — FY 2026", cell("A1").text)
        assertTrue(cell("A1").bold)
        assertEquals(16f, cell("A1").style.sizePt)
        assertEquals(HorizontalAlign.CENTER, cell("A1").style.horizontal)
        assertTrue(CellRange(0, 0, 0, 5) in sales.layout.merges)
        assertEquals(32f, sales.layout.rowHeights[0])
    }

    @Test
    fun `the header row is white bold on the theme accent`() {
        val header = cell("C2")
        assertEquals("Revenue", header.text)
        assertTrue(header.bold)
        assertEquals(0xFFFFFF, header.style.textColor)
        // openpyxl writes the Office 2007 theme, whose accent1 is 4F81BD — read from
        // the file's own theme part, not assumed.
        assertEquals(0x4F81BD, header.style.fillColor)
        assertEquals(0x000000, header.style.borderBottom)
    }

    @Test
    fun `currency, percent and dates read as Excel shows them`() {
        assertEquals("₹1,234,567.50", cell("C3").text)
        assertEquals(1234567.5, cell("C3").number!!, 0.0)
        assertEquals("-₹45,230.25", cell("C4").text)
        assertEquals(0xFF0000, cell("C4").style.textColor)
        assertEquals("12.5%", cell("D3").text)
        assertEquals("-3.2%", cell("D4").text)
        assertEquals("0.0%", cell("D5").text)
        assertEquals("14-Jul-26", cell("E3").text)
        assertNull(cell("E3").number)
        assertTrue(cell("E3").isDateTime)
    }

    @Test
    fun `cell styles, fills, wrapping and borders`() {
        assertTrue(cell("B3").style.italic && cell("B3").style.underline)
        assertEquals(0xFFF2CC, cell("A4").style.fillColor)
        assertTrue(cell("F6").style.wrap)
        assertEquals(0x999999, cell("A3").style.borderLeft)
    }

    @Test
    fun `layout comes through - widths, a hidden column, frozen panes`() {
        assertEquals(18f, sales.layout.columnWidths[2]!!, 0.01f)
        assertTrue(6 in sales.layout.hiddenColumns)
        assertEquals(2, sales.layout.frozenRows)
        assertEquals(1, sales.layout.frozenColumns)
    }

    @Test
    fun `booleans, a formula with no saved result, and the note that explains it`() {
        assertEquals("TRUE", cell("A11").text)
        assertEquals("", cell("C8").text)
        assertTrue(book.notes.any { it.contains("without their results") })
    }

    @Test
    fun `elapsed time, a clock time, a fraction and scientific notation`() {
        val time = book.sheets[1].rows[1].map { it.text }
        assertEquals(listOf("27:00:00", "4:30 PM", "1 1/2", "1.23E+08"), time)
    }
}
