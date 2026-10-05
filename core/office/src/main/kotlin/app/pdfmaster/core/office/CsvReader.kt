package app.pdfmaster.core.office

import app.pdfmaster.core.model.Cell
import app.pdfmaster.core.model.SheetLayout
import app.pdfmaster.core.model.Workbook
import app.pdfmaster.core.model.Worksheet
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * CSV and TSV into a one-sheet [Workbook], so they open in the same viewer as
 * Excel.
 *
 * Modelled on Papa Parse, the parser most of the web uses, because "CSV" is
 * less a format than a family of habits:
 *
 * - **Encoding.** A UTF-8 byte-order mark is not data and is dropped; UTF-16
 *   with a BOM (Excel's "Unicode text") is decoded as such; anything that is
 *   not valid UTF-8 is read as Windows-1252, which is what an old Excel on
 *   Windows saved it as.
 * - **Delimiter.** Comma, semicolon (most of Europe, where the comma is the
 *   decimal point), tab or pipe — guessed the way Papa does: the one that
 *   splits the first rows into the most consistent number of fields.
 * - **Quotes** per RFC 4180: a quoted field may hold the delimiter, a doubled
 *   quote and line breaks. A quote in the middle of an unquoted field is just
 *   a character, as every spreadsheet treats it.
 * - **Line endings** CRLF, LF or a lone CR (old Mac exports).
 *
 * A first row of words above rows with numbers is taken as a header: bolded
 * and frozen, as anyone would set it up by hand.
 */
class CsvReader {

    fun read(bytes: ByteArray, fileName: String? = null): Workbook {
        val text = decode(bytes)
        val delimiter = if (fileName.isTabSeparated()) '\t' else guessDelimiter(text)
        val parsed = parse(text, delimiter, MAX_CELLS)

        val notes = buildList {
            if (parsed.unclosedQuote) add("A quote in this file is never closed, so everything after it is in one cell.")
            if (parsed.truncated) add("This file is very large. Only the first ${parsed.rows.size} rows are shown.")
        }
        val header = looksLikeHeader(parsed.rows)
        val rows = parsed.rows.mapIndexed { index, row ->
            row.map { Cell.of(it, bold = header && index == 0) }
        }
        return Workbook(
            sheets = listOf(
                Worksheet(
                    name = fileName?.substringBeforeLast('.')?.ifBlank { null } ?: "Sheet1",
                    rows = rows,
                    layout = SheetLayout(
                        columnWidths = estimateWidths(parsed.rows),
                        frozenRows = if (header) 1 else 0,
                    ),
                ),
            ),
            notes = notes,
        )
    }

    internal class Parsed(val rows: List<List<String>>, val unclosedQuote: Boolean, val truncated: Boolean)

    internal companion object {
        const val MAX_CELLS = 2_000_000
        private val CANDIDATES = listOf(',', ';', '\t', '|')
        private const val GUESS_ROWS = 10

        fun decode(bytes: ByteArray): String {
            fun has(vararg prefix: Int) = bytes.size >= prefix.size && prefix.indices.all { (bytes[it].toInt() and 0xFF) == prefix[it] }
            return when {
                has(0xEF, 0xBB, 0xBF) -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
                has(0xFF, 0xFE) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
                has(0xFE, 0xFF) -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
                else -> try {
                    Charsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes)).toString()
                } catch (_: CharacterCodingException) {
                    String(bytes, Charset.forName("windows-1252"))
                }
            }
        }

        /**
         * Papa Parse's rule: parse the first rows with each candidate and keep
         * the one whose rows agree best on a field count above one. Ties go to
         * the one that splits into more fields.
         */
        fun guessDelimiter(text: String): Char {
            var best = ','
            var bestDelta = Int.MAX_VALUE
            var bestAverage = 0.0
            for (candidate in CANDIDATES) {
                val rows = parse(text, candidate, Int.MAX_VALUE, GUESS_ROWS).rows.filter { row -> row.any { it.isNotEmpty() } }
                if (rows.isEmpty()) continue
                val counts = rows.map { it.size }
                val average = counts.average()
                if (average < 1.99) continue
                val delta = counts.zipWithNext { a, b -> kotlin.math.abs(a - b) }.sum()
                if (delta < bestDelta || (delta == bestDelta && average > bestAverage)) {
                    best = candidate
                    bestDelta = delta
                    bestAverage = average
                }
            }
            return best
        }

        fun parse(text: String, delimiter: Char, maxCells: Int, maxRows: Int = Int.MAX_VALUE): Parsed {
            val rows = mutableListOf<List<String>>()
            var row = mutableListOf<String>()
            val field = StringBuilder()
            var quoted = false
            var fieldStart = true
            var wasQuoted = false
            var cells = 0
            var truncated = false
            var i = 0

            fun endField() {
                row += field.toString()
                field.clear()
                fieldStart = true
                wasQuoted = false
            }
            fun endRow(): Boolean {
                endField()
                rows += row
                cells += row.size
                row = mutableListOf()
                if (cells > maxCells) { truncated = true; return false }
                return rows.size < maxRows
            }

            while (i < text.length) {
                val c = text[i]
                if (quoted) {
                    if (c == '"') {
                        if (i + 1 < text.length && text[i + 1] == '"') { field.append('"'); i++ } else quoted = false
                    } else {
                        field.append(c)
                    }
                } else when {
                    c == '"' && fieldStart -> { quoted = true; wasQuoted = true; fieldStart = false }
                    c == delimiter -> endField()
                    c == '\n' || c == '\r' -> {
                        if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                        if (!endRow()) return Parsed(rows, false, truncated)
                    }
                    else -> { field.append(c); fieldStart = false }
                }
                i++
            }
            val unclosed = quoted
            // The last line has no line break after it — unless the file ended
            // with one, which leaves nothing to add.
            if (field.isNotEmpty() || row.isNotEmpty() || wasQuoted || unclosed) endRow()
            return Parsed(rows, unclosed, truncated)
        }

        /**
         * A header is a first row of words over later rows that hold numbers
         * in at least one of the same columns. A file of names alone has no
         * header to find, and guessing one would bold a real row.
         */
        fun looksLikeHeader(rows: List<List<String>>): Boolean {
            if (rows.size < 2) return false
            val first = rows.first()
            if (first.isEmpty() || first.any { it.isBlank() || Cell.of(it).number != null }) return false
            return rows.drop(1).take(50).any { row -> row.any { Cell.of(it).number != null } }
        }

        /** Column widths from the longest value in the first rows, in Excel's character units. */
        fun estimateWidths(rows: List<List<String>>): Map<Int, Float> {
            val widths = mutableMapOf<Int, Float>()
            rows.take(200).forEach { row ->
                row.forEachIndexed { column, value ->
                    val longest = value.lineSequence().maxOfOrNull { it.length } ?: 0
                    val chars = (longest + 1).toFloat().coerceIn(4f, 50f)
                    if (chars > (widths[column] ?: 0f)) widths[column] = chars
                }
            }
            return widths
        }

        private fun String?.isTabSeparated(): Boolean {
            val extension = this?.substringAfterLast('.', "")?.lowercase()
            return extension == "tsv" || extension == "tab"
        }
    }
}
