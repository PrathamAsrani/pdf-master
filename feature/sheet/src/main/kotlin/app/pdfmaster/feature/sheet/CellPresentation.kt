package app.pdfmaster.feature.sheet

import app.pdfmaster.core.model.Cell
import app.pdfmaster.core.model.HorizontalAlign

/**
 * The display rules a spreadsheet reader expects without ever being told
 * them, kept apart from drawing so each one is tested.
 */
internal object CellPresentation {

    /**
     * Excel's General alignment: numbers right, TRUE/FALSE and errors centred,
     * text left. An explicit alignment always wins.
     */
    fun alignment(cell: Cell): HorizontalAlign {
        if (cell.style.horizontal != HorizontalAlign.GENERAL) return cell.style.horizontal
        return when {
            cell.number != null || cell.isDateTime -> HorizontalAlign.RIGHT
            cell.text == "TRUE" || cell.text == "FALSE" || cell.text.startsWith("#") && cell.text.endsWith("!") ->
                HorizontalAlign.CENTER
            looksLikeDateOrTime(cell.text) -> HorizontalAlign.RIGHT
            else -> HorizontalAlign.LEFT
        }
    }

    /**
     * Whether the cell is a number underneath — a value, or a date or time,
     * which Excel stores as a number. Numbers never spill and never cut off.
     */
    fun isNumeric(cell: Cell): Boolean = cell.number != null || cell.isDateTime || looksLikeDateOrTime(cell.text)

    /** A formatted date or time is a number underneath and sits right, as Excel shows it. */
    private fun looksLikeDateOrTime(text: String): Boolean =
        text.isNotEmpty() && text.first().isDigit() && text.all { it.isDigit() || it in "/-:. APMapm" } &&
            text.any { it == '/' || it == ':' || it == '-' }

    /**
     * Text too long for its cell runs on over empty neighbours, as in Excel: to
     * the right when left-aligned, to the left when right-aligned, both ways
     * when centred. It stops at the first cell with something in it, at a
     * merge, or after [limit] columns. Wrapped text and numbers never spill.
     *
     * @return the first and last column the text may use.
     */
    fun spill(
        row: List<Cell>,
        column: Int,
        columnCount: Int,
        isMerged: (Int) -> Boolean,
        limit: Int = MAX_SPILL,
    ): IntRange {
        val cell = row.getOrNull(column) ?: return column..column
        if (cell.text.isEmpty() || cell.style.wrap || isNumeric(cell)) return column..column
        fun free(c: Int) = c in 0 until columnCount && row.getOrNull(c)?.text.isNullOrEmpty() && !isMerged(c)
        var first = column
        var last = column
        val align = alignment(cell)
        if (align == HorizontalAlign.LEFT || align == HorizontalAlign.CENTER) {
            while (last - column < limit && free(last + 1)) last++
        }
        if (align == HorizontalAlign.RIGHT || align == HorizontalAlign.CENTER) {
            while (column - first < limit && free(first - 1)) first--
        }
        return first..last
    }

    /**
     * A number that does not fit is shown as hashes, never cut off: a cut-off
     * "1,234,567" reads as "1,234", which is a different number.
     */
    fun fitNumber(text: String, fits: Boolean, hashesThatFit: Int): String =
        if (fits) text else "#".repeat(hashesThatFit.coerceAtLeast(1))

    private const val MAX_SPILL = 20
}
