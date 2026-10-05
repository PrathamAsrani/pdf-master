package app.pdfmaster.core.model

/**
 * A spreadsheet, as much of one as converting to and from a page can honour.
 *
 * Deliberately values and not formulas. A .xlsx stores both the formula and the
 * number it last produced, and only the number can go on a page; carrying the
 * formula would mean promising to recalculate it, which needs an evaluator this
 * app has no business containing. What a reader sees printed is what converts.
 *
 * The same reasoning excludes charts and pivot tables, which are reported in
 * [notes] rather than half-drawn — with one useful exception noted on
 * [Worksheet]: a pivot table's *result* is ordinary cells and does convert.
 */
data class Workbook(
    val sheets: List<Worksheet> = emptyList(),
    /** What the reader could not carry across, in words a person can read. */
    val notes: List<String> = emptyList(),
    /** The sheet the file was saved on, which is the one a viewer opens at. */
    val activeSheet: Int = 0,
) {
    val isEmpty: Boolean get() = sheets.all { it.isEmpty }

    val cellCount: Int get() = sheets.sumOf { sheet -> sheet.rows.sumOf { it.size } }
}

/**
 * One sheet: a grid of cells, ragged at the right.
 *
 * Rows hold only as many cells as they need, so a sheet with one long row and
 * many short ones costs what it looks like rather than a full rectangle of
 * blanks. [columnCount] is the widest row.
 */
data class Worksheet(
    val name: String = "Sheet1",
    val rows: List<List<Cell>> = emptyList(),
    /**
     * How the sheet is laid out, for viewing. Converting ignores all of it —
     * a page has its own widths — so every field has a default that means
     * "nothing special" and the converter never has to know these exist.
     */
    val layout: SheetLayout = SheetLayout(),
) {
    val isEmpty: Boolean get() = rows.all { row -> row.all { it.isBlank } }
    val columnCount: Int get() = rows.maxOfOrNull { it.size } ?: 0
}

/**
 * One cell.
 *
 * [text] is what a reader sees, already formatted — "1,234" or "14/07/2026",
 * not the raw number. [number] is the value behind it when there is one, so a
 * converted sheet still adds up in Excel instead of arriving as a column of
 * strings that look like numbers.
 */
data class Cell(
    val text: String = "",
    val number: Double? = null,
    val bold: Boolean = false,
    /** Everything else about how the cell looks. [bold] stays separate: the converter uses it. */
    val style: CellStyle = CellStyle.PLAIN,
    /**
     * A date or time: a number underneath, shown as text. [number] stays null
     * for these — a serial number means nothing on a page — so the viewer is
     * told separately that it lines up and never spills like one.
     */
    val isDateTime: Boolean = false,
) {
    val isBlank: Boolean get() = text.isBlank() && number == null

    companion object {
        val EMPTY = Cell()

        /**
         * A cell from text that may be a number.
         *
         * Thousands separators are stripped before the attempt, because a
         * column of "4,33,335" read as text is a column Excel cannot total —
         * and that is most of the reason anyone converts a PDF to a sheet.
         * Anything else keeps its text and no value, which is the safe way
         * round: a wrong number is worse than a string.
         */
        fun of(text: String, bold: Boolean = false): Cell {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return EMPTY

            val cleaned = trimmed
                .removePrefix(CURRENCY_RUPEE)
                .removePrefix("$")
                .trim()
                .replace(",", "")
            val number = cleaned.toDoubleOrNull()
                ?.takeIf { cleaned.isNotEmpty() && cleaned.any(Char::isDigit) }
            return Cell(text = trimmed, number = number, bold = bold)
        }

        private const val CURRENCY_RUPEE = "₹"
    }
}

/**
 * Column widths, row heights, merged and frozen areas: the sheet's geometry as
 * the author left it. Widths are Excel's own unit — the width of a digit in the
 * default font — and heights are points, so the viewer converts once.
 */
data class SheetLayout(
    val columnWidths: Map<Int, Float> = emptyMap(),
    val defaultColumnWidth: Float = DEFAULT_COLUMN_WIDTH,
    val rowHeights: Map<Int, Float> = emptyMap(),
    val defaultRowHeight: Float = DEFAULT_ROW_HEIGHT,
    val hiddenColumns: Set<Int> = emptySet(),
    val hiddenRows: Set<Int> = emptySet(),
    val merges: List<CellRange> = emptyList(),
    /** Rows and columns held still while the rest scrolls — Excel's freeze panes. */
    val frozenRows: Int = 0,
    val frozenColumns: Int = 0,
    val showGridLines: Boolean = true,
) {
    companion object {
        /** Excel's default: 8.43 characters of Calibri 11. */
        const val DEFAULT_COLUMN_WIDTH = 8.43f
        const val DEFAULT_ROW_HEIGHT = 15f
    }
}

/** A block of cells, zero-based and inclusive: A1:C2 is rows 0–1, columns 0–2. */
data class CellRange(val firstRow: Int, val firstColumn: Int, val lastRow: Int, val lastColumn: Int) {
    operator fun contains(cell: Pair<Int, Int>): Boolean =
        cell.first in firstRow..lastRow && cell.second in firstColumn..lastColumn
}

enum class HorizontalAlign {
    /** Excel's default: text to the left, numbers to the right. */
    GENERAL,
    LEFT,
    CENTER,
    RIGHT,
}

enum class VerticalAlign { TOP, CENTER, BOTTOM }

/**
 * How a cell looks. Colours are 0xRRGGBB, null for "the default". A border
 * side is its colour, or null for none.
 */
data class CellStyle(
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val textColor: Int? = null,
    val fillColor: Int? = null,
    /** Points; 0 means the sheet's default size. */
    val sizePt: Float = 0f,
    val horizontal: HorizontalAlign = HorizontalAlign.GENERAL,
    val vertical: VerticalAlign = VerticalAlign.BOTTOM,
    val wrap: Boolean = false,
    val borderTop: Int? = null,
    val borderRight: Int? = null,
    val borderBottom: Int? = null,
    val borderLeft: Int? = null,
) {
    val isPlain: Boolean get() = this == PLAIN

    companion object {
        val PLAIN = CellStyle()
    }
}
