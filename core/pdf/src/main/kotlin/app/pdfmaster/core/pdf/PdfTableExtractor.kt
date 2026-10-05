package app.pdfmaster.core.pdf

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds the tables on a PDF page.
 *
 * There is no such thing as a table in a PDF. There are glyphs at coordinates
 * and, sometimes, lines drawn near them, and every tool that claims to extract
 * tables is guessing from one or the other. The field has settled on two names
 * for the two guesses, and this implements both:
 *
 * - **Lattice** reads the rules the document actually drew. Where a table has
 *   borders this is not a guess at all: the grid is in the file, and the cells
 *   are whatever the lines enclose. It is exact when it applies and silent when
 *   it does not.
 * - **Stream** infers columns from where text *is not* — the vertical channels
 *   of whitespace that run down a page. It works on the majority of documents,
 *   which draw no lines at all, and it is fooled by a paragraph that happens to
 *   have a ragged edge.
 *
 * Lattice is tried first and stream is the fallback, which is the order every
 * comparison of these tools recommends. Which one produced a given table is
 * reported, because a stream table deserves more suspicion than a lattice one.
 */
class PdfTableExtractor {

    enum class Method { LATTICE, STREAM }

    class Table(
        val rows: List<List<String>>,
        val method: Method,
        /** Zero-based page this came off. */
        val pageIndex: Int,
    ) {
        val columnCount: Int get() = rows.maxOfOrNull { it.size } ?: 0
        val isEmpty: Boolean get() = rows.isEmpty() || columnCount == 0
    }

    /** Every table on every page, in reading order. */
    fun extract(pdf: ByteArray): List<Table> {
        val graph = runCatching { PdfObjectGraph.parse(pdf) }.getOrNull() ?: return emptyList()
        val pages = graph.pages()
        val pageText = PdfPageText()

        return pages.indices.flatMap { index ->
            val cells = runCatching { pageText.runs(pdf, index) }.getOrDefault(emptyList())
                .filter { it.text.isNotBlank() }
            if (cells.isEmpty()) return@flatMap emptyList()

            val rules = runCatching { rulesOn(graph, pages[index], index) }.getOrDefault(Rules())
            val lattice = lattice(cells, rules, index)
            if (lattice != null) listOf(lattice) else listOfNotNull(stream(cells, index))
        }
    }

    // ---- lattice: the lines the document drew -------------------------------

    private class Rules(
        /** Vertical rules, as x positions. */
        val verticals: List<Float> = emptyList(),
        /** Horizontal rules, as y positions in the same top-left space as text. */
        val horizontals: List<Float> = emptyList(),
    )

    /**
     * Builds a table from the ruling lines, or null when there are too few to
     * be a grid.
     *
     * Two verticals and two horizontals is a box, not a table; a real one needs
     * at least three of each — two edges and a divider — or every bordered
     * paragraph on the page would be read as a one-cell table.
     */
    private fun lattice(
        cells: List<PageTextRun>,
        rules: Rules,
        pageIndex: Int,
    ): Table? {
        val columns = cluster(rules.verticals, RULE_TOLERANCE)
        val rows = cluster(rules.horizontals, RULE_TOLERANCE)
        if (columns.size < MIN_RULES || rows.size < MIN_RULES) return null

        val grid = List(rows.size - 1) { MutableList(columns.size - 1) { StringBuilder() } }
        var placed = 0

        for (run in cells) {
            val centreX = run.rect.left + run.rect.width / 2f
            val centreY = run.rect.top + run.rect.height / 2f
            val column = columns.indexOfLast { it <= centreX }
            val row = rows.indexOfLast { it <= centreY }
            if (column !in 0 until columns.size - 1 || row !in 0 until rows.size - 1) continue

            val cell = grid[row][column]
            if (cell.isNotEmpty()) cell.append(' ')
            cell.append(run.text.trim())
            placed++
        }

        // Lines that enclose almost none of the page's text are a border or a
        // chart, not a table. Falling through to stream is better than a grid
        // of empty cells with the real text missing.
        if (placed < cells.size * MIN_PLACED_FRACTION) return null

        val out = trim(grid.map { row -> row.map { it.toString() } })
        return if (out.isEmpty()) null else Table(out, Method.LATTICE, pageIndex)
    }

    /**
     * The ruling lines on a page.
     *
     * Read as painted paths whose box is long and thin — which is how a PDF
     * draws a rule whether it strokes a line or fills a one-point rectangle.
     * Both are common and a reader that handles only one misses half the
     * bordered tables in the world.
     */
    private fun rulesOn(graph: PdfObjectGraph, page: PdfDictionary, pageIndex: Int): Rules {
        val content = contentOf(graph, page)
        val space = PageDisplaySpace.of(graph, page)
        val verticals = mutableListOf<Float>()
        val horizontals = mutableListOf<Float>()

        walkPaths(content) { x0, y0, x1, y1 ->
            val width = abs(x1 - x0)
            val height = abs(y1 - y0)
            // Long and thin in one direction, and long enough to be a rule.
            if (height <= RULE_THICKNESS && width >= MIN_RULE_LENGTH) {
                val top = space.display(min(x0, x1), max(y0, y1), 0f, 0f)
                horizontals += top.top
            } else if (width <= RULE_THICKNESS && height >= MIN_RULE_LENGTH) {
                val left = space.display(min(x0, x1), max(y0, y1), 0f, 0f)
                verticals += left.left
            }
        }
        return Rules(verticals, horizontals)
    }

    /** Runs the page's content, reporting the box of every painted path. */
    private fun walkPaths(content: ByteArray, onPath: (Float, Float, Float, Float) -> Unit) {
        val lexer = ContentLexer(content)
        val operands = mutableListOf<PdfObject>()
        val stack = ArrayDeque<FloatArray>()
        var ctm = floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f)
        var box: FloatArray? = null
        var at = 0

        fun note(x: Float, y: Float) {
            val px = x * ctm[0] + y * ctm[2] + ctm[4]
            val py = x * ctm[1] + y * ctm[3] + ctm[5]
            box = box?.let {
                floatArrayOf(min(it[0], px), min(it[1], py), max(it[2], px), max(it[3], py))
            } ?: floatArrayOf(px, py, px, py)
        }

        while (at < content.size) {
            val token = lexer.next(at) ?: break
            at = token.end
            when (val value = token.value) {
                is PdfObject -> {
                    operands += value
                    if (operands.size > MAX_OPERANDS) operands.removeAt(0)
                }
                is String -> {
                    val numbers = operands.mapNotNull { (it as? PdfNumber)?.value?.toFloat() }
                    when (value) {
                        "q" -> stack.addLast(ctm.copyOf())
                        "Q" -> stack.removeLastOrNull()?.let { ctm = it }
                        "cm" -> if (numbers.size >= 6) {
                            ctm = multiply(numbers.takeLast(6).toFloatArray(), ctm)
                        }
                        "re" -> if (numbers.size >= 4) {
                            val x = numbers[numbers.size - 4]
                            val y = numbers[numbers.size - 3]
                            note(x, y)
                            note(x + numbers[numbers.size - 2], y + numbers[numbers.size - 1])
                        }
                        "m", "l" -> if (numbers.size >= 2) {
                            note(numbers[numbers.size - 2], numbers[numbers.size - 1])
                        }
                        "c", "v", "y" -> numbers.takeLast(6).chunked(2)
                            .forEach { if (it.size == 2) note(it[0], it[1]) }
                        in PAINTS -> {
                            box?.let { onPath(it[0], it[1], it[2], it[3]) }
                            box = null
                        }
                        "n" -> box = null
                        else -> Unit
                    }
                    operands.clear()
                }
            }
        }
    }

    private fun multiply(a: FloatArray, b: FloatArray) = floatArrayOf(
        a[0] * b[0] + a[1] * b[2],
        a[0] * b[1] + a[1] * b[3],
        a[2] * b[0] + a[3] * b[2],
        a[2] * b[1] + a[3] * b[3],
        a[4] * b[0] + a[5] * b[2] + b[4],
        a[4] * b[1] + a[5] * b[3] + b[5],
    )

    private fun contentOf(graph: PdfObjectGraph, page: PdfDictionary): ByteArray {
        val contents = graph.resolve(page["Contents"])
        val streams = when (contents) {
            is PdfArrayObject -> contents.items.mapNotNull { graph.resolve(it) as? PdfStreamObject }
            is PdfStreamObject -> listOf(contents)
            else -> emptyList()
        }
        return streams.fold(ByteArray(0)) { all, stream -> all + graph.decoded(stream) + '\n'.code.toByte() }
    }

    // ---- stream: the channels of whitespace ---------------------------------

    /**
     * Builds a table from where the text is not.
     *
     * Lines are grouped into rows by their vertical position, and a column
     * boundary is a vertical channel that no line's text crosses. A page of
     * prose has no such channel and produces no table, which is the check that
     * stops every document being read as a one-column spreadsheet.
     */
    private fun stream(cells: List<PageTextRun>, pageIndex: Int): Table? {
        val rows = groupIntoRows(cells)
        if (rows.size < MIN_ROWS) return null

        // Only rows with several pieces can suggest columns; a full-width
        // heading spans them all and would close every channel.
        val candidates = rows.filter { it.size >= 2 }
        if (candidates.size < MIN_ROWS) return null

        val boundaries = channels(candidates)
        if (boundaries.isEmpty()) return null

        val grid = rows.map { row ->
            val cellsInRow = MutableList(boundaries.size + 1) { StringBuilder() }
            for (run in row) {
                val centre = run.rect.left + run.rect.width / 2f
                val column = boundaries.count { it <= centre }
                val cell = cellsInRow[column.coerceIn(0, boundaries.size)]
                if (cell.isNotEmpty()) cell.append(' ')
                cell.append(run.text.trim())
            }
            cellsInRow.map { it.toString() }
        }
        val out = trim(grid)
        return if (out.size < MIN_ROWS) null else Table(out, Method.STREAM, pageIndex)
    }

    /** Lines whose vertical middles are within half a line of each other. */
    private fun groupIntoRows(cells: List<PageTextRun>): List<List<PageTextRun>> {
        val sorted = cells.sortedBy { it.rect.top }
        val rows = mutableListOf<MutableList<PageTextRun>>()
        for (run in sorted) {
            val row = rows.lastOrNull()
            val gap = row?.let { abs(run.rect.top - it.first().rect.top) } ?: Float.MAX_VALUE
            if (row != null && gap <= run.sizePt * ROW_TOLERANCE) {
                row += run
            } else {
                rows += mutableListOf(run)
            }
        }
        return rows.map { row -> row.sortedBy { it.rect.left } }
    }

    /**
     * The x positions where a vertical channel runs clear through every row.
     *
     * A boundary has to be clear in *every* candidate row, not most of them:
     * one row whose text crosses the channel means the column does not exist
     * there, and a table with a column that is only sometimes a column is worse
     * than no table at all.
     */
    private fun channels(rows: List<List<PageTextRun>>): List<Float> {
        val left = rows.minOf { row -> row.minOf { it.rect.left } }
        val right = rows.maxOf { row -> row.maxOf { it.rect.right } }
        if (right - left < MIN_TABLE_WIDTH) return emptyList()

        // Walk the span in small steps and keep the ones nothing crosses.
        val step = MIN_CHANNEL_WIDTH / 2f
        val clear = mutableListOf<Float>()
        var x = left + step
        while (x < right) {
            val crossed = rows.any { row ->
                row.any { it.rect.left < x - GAP_TOLERANCE && it.rect.right > x + GAP_TOLERANCE }
            }
            if (!crossed) clear += x
            x += step
        }
        if (clear.isEmpty()) return emptyList()

        // Adjacent clear positions are one channel; its middle is the boundary.
        val boundaries = mutableListOf<Float>()
        var runStart = clear.first()
        var previous = clear.first()
        for (position in clear.drop(1)) {
            if (position - previous > step * 1.5f) {
                if (previous - runStart >= MIN_CHANNEL_WIDTH) boundaries += (runStart + previous) / 2f
                runStart = position
            }
            previous = position
        }
        if (previous - runStart >= MIN_CHANNEL_WIDTH) boundaries += (runStart + previous) / 2f

        return boundaries.take(MAX_COLUMNS - 1)
    }

    /**
     * Drops rows and columns that hold nothing.
     *
     * A page border is two more rules, so a bordered page gives every table an
     * empty column down each side and an empty row top and bottom. They are
     * real cells in the grid the lines describe and noise in the table anyone
     * wanted, and in a spreadsheet they push every real column along.
     */
    private fun trim(rows: List<List<String>>): List<List<String>> {
        val kept = rows.filterNot { row -> row.all { it.isBlank() } }
        if (kept.isEmpty()) return emptyList()

        val width = kept.maxOf { it.size }
        val usedColumns = (0 until width).filter { column ->
            kept.any { row -> row.getOrNull(column)?.isNotBlank() == true }
        }
        if (usedColumns.isEmpty()) return emptyList()

        return kept.map { row -> usedColumns.map { row.getOrNull(it).orEmpty() } }
    }

    /** Positions within [tolerance] of each other, collapsed to their average. */
    private fun cluster(values: List<Float>, tolerance: Float): List<Float> {
        if (values.isEmpty()) return emptyList()
        val sorted = values.sorted()
        val out = mutableListOf<Float>()
        var group = mutableListOf(sorted.first())
        for (value in sorted.drop(1)) {
            if (value - group.last() <= tolerance) {
                group += value
            } else {
                out += group.average().toFloat()
                group = mutableListOf(value)
            }
        }
        out += group.average().toFloat()
        return out
    }

    private companion object {
        /** Thinner than this and a painted box is a rule, not a shape. */
        const val RULE_THICKNESS = 3f
        const val MIN_RULE_LENGTH = 18f
        const val RULE_TOLERANCE = 3f

        /** Two lines make a box; a table needs a divider as well. */
        const val MIN_RULES = 3
        const val MIN_PLACED_FRACTION = 0.5f

        const val MIN_ROWS = 3
        const val ROW_TOLERANCE = 0.6f
        const val MIN_TABLE_WIDTH = 72f

        /** A gap narrower than this is word spacing, not a column boundary. */
        const val MIN_CHANNEL_WIDTH = 8f
        const val GAP_TOLERANCE = 0.5f
        const val MAX_COLUMNS = 32
        const val MAX_OPERANDS = 8

        val PAINTS = setOf("S", "s", "f", "F", "f*", "B", "B*", "b", "b*")
    }
}
