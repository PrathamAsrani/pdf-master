package app.pdfmaster.core.office

import app.pdfmaster.core.model.Cell
import app.pdfmaster.core.model.CellRange
import app.pdfmaster.core.model.SheetLayout
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import javax.xml.parsers.SAXParserFactory

/**
 * One worksheet part, streamed.
 *
 * Streamed rather than parsed into a DOM because a sheet's XML is where a
 * workbook's size lives: a DOM costs roughly ten times the bytes it was read
 * from, which on a phone is the difference between a 30 MB sheet opening and
 * the app being killed. SAX is in both the JVM and Android, so this stays
 * testable without a device.
 *
 * Cells arrive by reference — `C7` — with the empty ones omitted, so the
 * grid is rebuilt by position, never by document order.
 */
internal class XlsxSheetParser(
    private val makeCell: (type: String?, style: Int?, value: String?, inlineText: String?) -> Cell?,
    private val maxCells: Int,
) {

    class Result(
        val rows: List<List<Cell>>,
        val layout: SheetLayout,
        val truncated: Boolean,
        /** Formulas saved with no result beside them — written by a program, never opened in Excel. */
        val formulasWithoutResults: Int = 0,
    )

    fun parse(xml: ByteArray): Result {
        val handler = Handler()
        runCatching {
            factory.newSAXParser().parse(ByteArrayInputStream(xml), handler)
        }.onFailure { if (it !is StopParsing) throw OfficeFormatException("A sheet in this workbook is damaged.") }
        return handler.result()
    }

    private object StopParsing : RuntimeException() {
        private fun readResolve(): Any = StopParsing
    }

    private inner class Handler : DefaultHandler() {
        private val byRow = sortedMapOf<Int, MutableMap<Int, Cell>>()
        private val columnWidths = mutableMapOf<Int, Float>()
        private val rowHeights = mutableMapOf<Int, Float>()
        private val hiddenColumns = mutableSetOf<Int>()
        private val hiddenRows = mutableSetOf<Int>()
        private val merges = mutableListOf<CellRange>()
        private var defaultColumnWidth = SheetLayout.DEFAULT_COLUMN_WIDTH
        private var defaultRowHeight = SheetLayout.DEFAULT_ROW_HEIGHT
        private var frozenRows = 0
        private var frozenColumns = 0
        private var showGridLines = true
        private var cellCount = 0
        private var truncated = false

        private var rowIndex = -1
        private var cellRef: String? = null
        private var cellType: String? = null
        private var cellStyle: Int? = null
        private var value: StringBuilder? = null
        private var inline: StringBuilder? = null
        private var inValue = false
        private var hasFormula = false
        private var formulasWithoutResults = 0
        private var inInlineText = false
        private var nextColumn = 0

        override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
            when (local(localName, qName)) {
                "sheetFormatPr" -> {
                    attributes.value("defaultRowHeight")?.toFloatOrNull()?.let { defaultRowHeight = it }
                    attributes.value("defaultColWidth")?.toFloatOrNull()?.let { defaultColumnWidth = it }
                }
                "col" -> {
                    val min = attributes.value("min")?.toIntOrNull() ?: return
                    val max = (attributes.value("max")?.toIntOrNull() ?: min).coerceAtMost(min + MAX_COLUMN_SPAN)
                    val width = attributes.value("width")?.toFloatOrNull()
                    val hidden = attributes.value("hidden").isTrue()
                    for (column in (min - 1) until max) {
                        if (width != null) columnWidths[column] = width
                        if (hidden) hiddenColumns += column
                    }
                }
                "row" -> {
                    rowIndex = attributes.value("r")?.toIntOrNull()?.minus(1) ?: (rowIndex + 1)
                    nextColumn = 0
                    attributes.value("ht")?.toFloatOrNull()?.let { rowHeights[rowIndex] = it }
                    if (attributes.value("hidden").isTrue()) hiddenRows += rowIndex
                }
                "c" -> {
                    cellRef = attributes.value("r")
                    cellType = attributes.value("t")
                    cellStyle = attributes.value("s")?.toIntOrNull()
                    value = null
                    inline = null
                    hasFormula = false
                }
                "f" -> hasFormula = true
                "v" -> { inValue = true; value = StringBuilder() }
                "is" -> inline = StringBuilder()
                "t" -> if (inline != null) inInlineText = true
                "mergeCell" -> attributes.value("ref")?.let(::range)?.let { merges += it }
                "sheetView" -> if (attributes.value("showGridLines").isFalse()) showGridLines = false
                "pane" -> {
                    val state = attributes.value("state")
                    if (state == "frozen" || state == "frozenSplit") {
                        frozenColumns = attributes.value("xSplit")?.toDoubleOrNull()?.toInt() ?: 0
                        frozenRows = attributes.value("ySplit")?.toDoubleOrNull()?.toInt() ?: 0
                    }
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inValue) value?.appendRange(ch, start, start + length)
            if (inInlineText) inline?.appendRange(ch, start, start + length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String) {
            when (local(localName, qName)) {
                "v" -> inValue = false
                "t" -> inInlineText = false
                "c" -> finishCell()
            }
        }

        private fun finishCell() {
            val ref = cellRef
            val column = ref?.let(::columnOf) ?: nextColumn
            val row = ref?.let(::rowOf)?.minus(1) ?: rowIndex
            nextColumn = column + 1
            if (row < 0 || row >= MAX_ROWS || column >= MAX_COLUMNS) return
            if (hasFormula && value.isNullOrBlank()) formulasWithoutResults++
            val cell = makeCell(cellType, cellStyle, value?.toString(), inline?.toString()) ?: return
            if (++cellCount > maxCells) {
                truncated = true
                throw StopParsing
            }
            byRow.getOrPut(row) { mutableMapOf() }[column] = cell
        }

        fun result(): Result {
            val highest = byRow.lastKeyOrNull() ?: -1
            val rows = (0..highest).map { r ->
                val cells = byRow[r] ?: return@map emptyList()
                val width = (cells.keys.maxOrNull() ?: -1) + 1
                List(width) { cells[it] ?: Cell.EMPTY }
            }
            return Result(
                rows = rows,
                layout = SheetLayout(
                    columnWidths = columnWidths,
                    defaultColumnWidth = defaultColumnWidth,
                    rowHeights = rowHeights,
                    defaultRowHeight = defaultRowHeight,
                    hiddenColumns = hiddenColumns,
                    hiddenRows = hiddenRows,
                    merges = merges,
                    frozenRows = frozenRows,
                    frozenColumns = frozenColumns,
                    showGridLines = showGridLines,
                ),
                truncated = truncated,
                formulasWithoutResults = formulasWithoutResults,
            )
        }
    }

    private fun java.util.SortedMap<Int, *>.lastKeyOrNull(): Int? = if (isEmpty()) null else lastKey()

    private fun local(localName: String?, qName: String): String =
        localName?.takeIf { it.isNotEmpty() } ?: qName.substringAfter(':')

    private fun Attributes.value(name: String): String? = getValue(name) ?: getValue("", name)

    private fun String?.isTrue() = this == "1" || this == "true"
    private fun String?.isFalse() = this == "0" || this == "false"

    companion object {
        /** Excel's own limits; anything past them is a damaged file. */
        const val MAX_ROWS = 1_048_576
        const val MAX_COLUMNS = 16_384

        /** A `<col min="1" max="16384">` styles every column; widths past this many are noise. */
        private const val MAX_COLUMN_SPAN = 1024

        /** "BC12" -> 54. */
        fun columnOf(reference: String): Int? {
            var value = 0
            var seen = false
            for (character in reference) {
                if (!character.isLetter()) break
                value = value * 26 + (character.uppercaseChar() - 'A' + 1)
                seen = true
            }
            return if (seen) value - 1 else null
        }

        /** "BC12" -> 12. */
        fun rowOf(reference: String): Int? = reference.dropWhile { it.isLetter() }.toIntOrNull()

        /** "A1:C3" -> rows 0–2, columns 0–2. A single cell is a range of one. */
        fun range(ref: String): CellRange? {
            val parts = ref.replace("$", "").split(':')
            val start = parts.first()
            val end = parts.getOrElse(1) { start }
            val c1 = columnOf(start) ?: return null
            val r1 = rowOf(start)?.minus(1) ?: return null
            val c2 = columnOf(end) ?: return null
            val r2 = rowOf(end)?.minus(1) ?: return null
            return CellRange(minOf(r1, r2), minOf(c1, c2), maxOf(r1, r2), maxOf(c1, c2))
        }

        /**
         * No DTDs, no external entities: a workbook is data, and a parser that
         * follows a URL or a file path named inside one reads whatever it says.
         */
        private val factory: SAXParserFactory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
    }
}
