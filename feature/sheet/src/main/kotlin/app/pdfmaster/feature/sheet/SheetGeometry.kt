package app.pdfmaster.feature.sheet

import app.pdfmaster.core.model.CellRange
import app.pdfmaster.core.model.Worksheet
import kotlin.math.floor

/**
 * Where every row and column of a sheet sits, in dp at zoom 1. Pure, so the
 * arithmetic the grid depends on is tested without a screen.
 *
 * Built once per sheet as prefix sums, so finding the cell under a finger or
 * the first row on screen is a binary search, not a walk — a 100,000-row CSV
 * scrolls as smoothly as a ten-row one.
 */
internal class SheetGeometry(sheet: Worksheet) {

    val rowCount: Int
    val columnCount: Int

    /** Rows and columns held still while the rest scrolls. */
    val frozenRows: Int = sheet.layout.frozenRows
    val frozenColumns: Int = sheet.layout.frozenColumns

    /** [rowTops][i] is the top of row i; the last entry is the bottom of the sheet. */
    private val rowTops: FloatArray
    private val columnLefts: FloatArray

    /** Merged areas by their top-left cell, and every other cell they cover. */
    private val mergeAt = HashMap<Long, CellRange>()
    private val covered = HashMap<Long, CellRange>()

    val width: Float get() = columnLefts.last()
    val height: Float get() = rowTops.last()

    init {
        val layout = sheet.layout
        val mergeRows = layout.merges.maxOfOrNull { it.lastRow + 1 } ?: 0
        val mergeColumns = layout.merges.maxOfOrNull { it.lastColumn + 1 } ?: 0
        rowCount = maxOf(sheet.rows.size, layout.frozenRows, mergeRows)
        columnCount = maxOf(sheet.columnCount, layout.frozenColumns, mergeColumns)

        columnLefts = FloatArray(columnCount + 1)
        for (c in 0 until columnCount) {
            val w = if (c in layout.hiddenColumns) 0f else charsToDp(layout.columnWidths[c] ?: layout.defaultColumnWidth)
            columnLefts[c + 1] = columnLefts[c] + w
        }
        rowTops = FloatArray(rowCount + 1)
        for (r in 0 until rowCount) {
            val points = layout.rowHeights[r] ?: autofit(sheet.rows.getOrNull(r), layout.defaultRowHeight, layout.columnWidths, layout.defaultColumnWidth)
            val h = if (r in layout.hiddenRows) 0f else pointsToDp(points)
            rowTops[r + 1] = rowTops[r] + h
        }
        for (range in layout.merges) {
            if (range.firstRow >= rowCount || range.firstColumn >= columnCount) continue
            mergeAt[key(range.firstRow, range.firstColumn)] = range
            for (r in range.firstRow..minOf(range.lastRow, rowCount - 1)) {
                for (c in range.firstColumn..minOf(range.lastColumn, columnCount - 1)) {
                    if (r != range.firstRow || c != range.firstColumn) covered[key(r, c)] = range
                }
            }
        }
    }

    fun rowTop(row: Int): Float = rowTops[row.coerceIn(0, rowCount)]
    fun rowHeight(row: Int): Float = rowTop(row + 1) - rowTop(row)
    fun columnLeft(column: Int): Float = columnLefts[column.coerceIn(0, columnCount)]
    fun columnWidth(column: Int): Float = columnLeft(column + 1) - columnLeft(column)

    /** The row containing [y], clamped to the sheet. */
    fun rowAt(y: Float): Int = indexAt(rowTops, y, rowCount)
    fun columnAt(x: Float): Int = indexAt(columnLefts, x, columnCount)

    /** The merged area anchored at this cell, if one is. */
    fun mergeAnchoredAt(row: Int, column: Int): CellRange? = mergeAt[key(row, column)]

    /** The merged area this cell is hidden inside (not its anchor), if any. */
    fun mergeCovering(row: Int, column: Int): CellRange? = covered[key(row, column)]

    /** Every merged area, for drawing the ones whose anchor has scrolled off. */
    val merges: Collection<CellRange> get() = mergeAt.values

    private fun indexAt(edges: FloatArray, position: Float, count: Int): Int {
        if (count == 0) return 0
        var low = 0
        var high = count - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (edges[mid] <= position) low = mid else high = mid - 1
        }
        return low
    }

    private fun key(row: Int, column: Int): Long = (row.toLong() shl 32) or column.toLong()

    companion object {
        /**
         * The height Excel gives a row it was never told the height of: one
         * line, or as many lines as its wrapped text needs at its column's
         * width. Excel measures the glyphs; this counts characters against
         * the column's width in characters, which is the unit that width is
         * in, so the estimate errs by a line at most.
         */
        fun autofit(row: List<app.pdfmaster.core.model.Cell>?, defaultHeight: Float, widths: Map<Int, Float>, defaultWidth: Float): Float {
            var lines = 1
            var tallestText = defaultHeight
            row?.forEachIndexed { column, cell ->
                val size = cell.style.sizePt
                if (size > 0f) tallestText = maxOf(tallestText, size * LINE_HEIGHT_PER_POINT)
                if (!cell.style.wrap || cell.text.isEmpty()) return@forEachIndexed
                val perLine = ((widths[column] ?: defaultWidth) * WRAP_FILL).toInt().coerceAtLeast(1)
                val needed = cell.text.split('\n').sumOf { paragraph -> maxOf(1, (paragraph.length + perLine - 1) / perLine) }
                lines = maxOf(lines, needed)
            }
            return maxOf(tallestText, lines * defaultHeight)
        }

        /** Excel's 15 pt row for 11 pt type: about 1.36 pt of row per point of type. */
        private const val LINE_HEIGHT_PER_POINT = 15f / 11f

        /** Average text is narrower than the digit a width is measured in. */
        private const val WRAP_FILL = 1.15f

        /**
         * Excel's column width is in characters of the default font's widest
         * digit — 7 px in Calibri 11 — plus 5 px of padding. One px at 96 dpi
         * is taken as one dp, which is the scale phone spreadsheet apps use.
         */
        fun charsToDp(chars: Float): Float = if (chars <= 0f) 0f else floor(chars * 7f + 5f)

        /** Row heights are points; at 96 dpi a point is 4/3 px. */
        fun pointsToDp(points: Float): Float = points * 4f / 3f

        /** 0 -> "A", 25 -> "Z", 26 -> "AA", as Excel names columns. */
        fun columnName(index: Int): String {
            var n = index + 1
            val out = StringBuilder()
            while (n > 0) {
                val rem = (n - 1) % 26
                out.append('A' + rem)
                n = (n - 1) / 26
            }
            return out.reverse().toString()
        }
    }
}
