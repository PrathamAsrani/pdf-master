package app.pdfmaster.core.office

import app.pdfmaster.core.model.Cell
import app.pdfmaster.core.model.Workbook
import app.pdfmaster.core.model.Worksheet
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Reads a .xlsx into a [Workbook].
 *
 * What converts is what a reader sees printed. A formula's *result* is stored
 * beside the formula and converts; the formula does not, because carrying it
 * would promise a recalculation this app cannot perform. A chart and a pivot
 * table are reported rather than drawn — but a pivot's visible figures are
 * ordinary cells in the sheet and come across like any others, which is worth
 * knowing before assuming a pivot is lost.
 *
 * Two things here are easy to get quietly wrong:
 *
 * - **A date is a number.** Excel stores 14 July 2026 as 46217, and a reader
 *   that does not consult the cell's number format converts a column of dates
 *   into a column of five-digit integers.
 * - **Excel thinks 1900 was a leap year.** It was not. Serial 60 is a day that
 *   never existed, so every date from 1 March 1900 is one higher than it should
 *   be. The bug came from Lotus 1-2-3, and OOXML *requires* it, so reading
 *   correctly means reproducing it.
 */
class XlsxReader {

    fun read(file: File): Workbook = file.inputStream().use { read(it) }

    fun read(input: InputStream): Workbook {
        val parts = unzip(input)
        val workbookXml = parts["xl/workbook.xml"]
            ?: throw OfficeFormatException("This .xlsx has no workbook — the file is damaged.")

        val relationships = parts["xl/_rels/workbook.xml.rels"]?.let(::parseRelationships).orEmpty()
        val strings = parts["xl/sharedStrings.xml"]?.let(::parseSharedStrings).orEmpty()
        val theme = XlsxStyles.theme(parts["xl/theme/theme1.xml"]?.let { parseOrNull(it) })
        val styles = XlsxStyles.parse(parts["xl/styles.xml"]?.let { parseOrNull(it) }, theme)

        val root = parseXml(workbookXml).documentElement
        val date1904 = root.childrenNamed("workbookPr").firstOrNull()?.attr("date1904")
            .let { it == "1" || it == "true" }
        val activeTab = root.childrenNamed("bookViews").firstOrNull()?.childrenNamed("workbookView")
            ?.firstOrNull()?.attr("activeTab")?.toIntOrNull() ?: 0
        val named = root.childrenNamed("sheets").firstOrNull()?.childrenNamed("sheet").orEmpty()

        val notes = sortedSetOf<String>()
        noteExtras(parts, notes)
        var budget = MAX_CELLS
        val cellOf = { type: String?, style: Int?, value: String?, inline: String? ->
            makeCell(type, styles[style], value, inline, strings, date1904)
        }

        fun readSheet(name: String, xml: ByteArray): Worksheet {
            val parsed = XlsxSheetParser(cellOf, budget.coerceAtLeast(0)).parse(xml)
            budget -= parsed.rows.sumOf { row -> row.size }
            if (parsed.truncated) notes += "This workbook is very large. Only the first part of \"$name\" is shown."
            if (parsed.formulasWithoutResults > 0) {
                // Excel saves each formula's result beside it; a file written by
                // a program often does not, and this app does not recalculate.
                notes += "Some formulas in this workbook were saved without their results, so those cells are " +
                    "empty here. Opening and saving it once in Excel or Google Sheets fills them in."
            }
            return Worksheet(name = name, rows = parsed.rows, layout = parsed.layout)
        }

        // A hidden sheet is the author's working, not something they meant to
        // show; the tab they left open is counted among the ones shown.
        var active = 0
        val sheets = mutableListOf<Worksheet>()
        named.forEachIndexed { index, entry ->
            val state = entry.attr("state")
            if (state == "hidden" || state == "veryHidden") return@forEachIndexed
            val target = relationships[entry.relationshipId()] ?: return@forEachIndexed
            val path = "xl/${target.removePrefix("/xl/").removePrefix("../")}"
            val sheetXml = parts[path] ?: return@forEachIndexed
            if (index == activeTab) active = sheets.size
            sheets += readSheet(entry.attr("name") ?: "Sheet", sheetXml)
        }
        if (sheets.isEmpty()) {
            // A workbook whose sheet list is unusable still has sheet parts.
            parts.keys.filter { it.matches(SHEET_PATH) }.sorted().forEach { path ->
                sheets += readSheet(path.substringAfterLast('/'), parts.getValue(path))
            }
        }

        return Workbook(sheets = sheets, notes = notes.toList(), activeSheet = active)
    }

    /**
     * One cell, shown as the sheet shows it. A number goes through its number
     * format — currency, percent, date — and keeps its value beside the text,
     * so a converted sheet still adds up; a date keeps only its text, because
     * its serial number would be meaningless on a page. The cached result of a
     * formula is in `<v>` beside the `<f>`; the formula itself is not carried.
     *
     * A cell with nothing in it is still kept when it is styled: a coloured
     * header band or a ruled box is mostly empty cells.
     */
    private fun makeCell(
        type: String?,
        format: XlsxStyles.Format,
        value: String?,
        inline: String?,
        strings: List<String>,
        date1904: Boolean,
    ): Cell? {
        fun text(t: String): Cell {
            val shown = NumberFormat.formatText(t, format.code)
            return Cell(text = shown.text, bold = format.bold, style = colored(format, shown.color))
        }
        val raw = value?.trim().orEmpty()
        return when {
            type == "inlineStr" -> text(inline.orEmpty())
            raw.isEmpty() -> if (format.style.isPlain && !format.bold) null else Cell(bold = format.bold, style = format.style)
            type == "s" -> text(strings.getOrNull(raw.toIntOrNull() ?: -1).orEmpty())
            type == "str" -> text(raw)
            type == "b" -> Cell(text = if (raw == "1") "TRUE" else "FALSE", bold = format.bold, style = format.style)
            type == "e" -> Cell(text = raw, bold = format.bold, style = format.style)
            else -> {
                val number = raw.toDoubleOrNull() ?: return text(raw)
                val shown = NumberFormat.format(number, format.code, date1904)
                val isDate = format.code?.let(NumberFormat::isDate) == true
                Cell(
                    text = shown.text,
                    number = if (isDate) null else number,
                    bold = format.bold,
                    style = colored(format, shown.color),
                    isDateTime = isDate,
                )
            }
        }
    }

    /** A number format's colour — `[Red]` for negatives — wins over the font's, as in Excel. */
    private fun colored(format: XlsxStyles.Format, numberColor: Int?) =
        if (numberColor == null) format.style else format.style.copy(textColor = numberColor)

    private fun parseOrNull(bytes: ByteArray) = runCatching { parseXml(bytes).documentElement }.getOrNull()

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val root = runCatching { parseXml(bytes).documentElement }.getOrNull() ?: return emptyList()
        return root.childrenNamed("si").map { item ->
            // A string split into runs by formatting is still one string, so
            // every <t> under it is joined rather than only the first.
            item.allDescendantsNamed("t").joinToString("") { it.textContent.orEmpty() }
        }
    }

    /** Says what is in the workbook that cannot come across. */
    private fun noteExtras(parts: Map<String, ByteArray>, notes: MutableSet<String>) {
        val charts = parts.keys.count { it.startsWith("xl/charts/chart") && it.endsWith(".xml") }
        val pivots = parts.keys.count { it.startsWith("xl/pivotTables/") && it.endsWith(".xml") }
        val images = parts.keys.count { it.startsWith("xl/media/") }

        if (charts > 0) {
            notes += if (charts == 1) {
                "The chart was left out — a chart is drawn from the data, and only the data converts."
            } else {
                "$charts charts were left out — a chart is drawn from the data, and only the data converts."
            }
        }
        if (pivots > 0) {
            // Worth saying precisely: people assume a pivot is lost entirely.
            notes += "A pivot table cannot be rebuilt on a page, but the figures it was showing are " +
                "ordinary cells and have come across."
        }
        if (images > 0) notes += "Pictures in the sheet were left out."
        if (parts.keys.any { it.startsWith("xl/comments") }) notes += "Cell comments were left out."
    }

    private fun Element.relationshipId(): String? =
        attr("id") ?: getAttribute("r:id").takeIf { it.isNotEmpty() }

    private fun parseRelationships(bytes: ByteArray): Map<String, String> =
        parseXml(bytes).documentElement.childrenNamed("Relationship").mapNotNull { element ->
            val id = element.getAttribute("Id")
            val target = element.getAttribute("Target")
            if (id.isNullOrEmpty() || target.isNullOrEmpty()) null else id to target
        }.toMap()

    private fun unzip(input: InputStream): Map<String, ByteArray> {
        val parts = mutableMapOf<String, ByteArray>()
        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            var total = 0L
            while (entry != null) {
                if (!entry.isDirectory) {
                    val bytes = zip.readBytes()
                    total += bytes.size
                    if (total > MAX_UNPACKED_BYTES) {
                        throw OfficeFormatException("This workbook is too large to open.")
                    }
                    parts[entry.name] = bytes
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        if (parts.isEmpty()) throw OfficeFormatException("This file is not a readable .xlsx.")
        return parts
    }

    private fun parseXml(bytes: ByteArray) =
        builderFactory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))

    private companion object {
        const val MAX_UNPACKED_BYTES = 256L * 1024 * 1024

        /**
         * Two million cells across the workbook — about 200 MB of objects, the
         * most a phone can hold beside everything else. Past it the rest is
         * left out and the viewer says so.
         */
        const val MAX_CELLS = 2_000_000

        val SHEET_PATH = Regex("xl/worksheets/sheet\\d+\\.xml")

        /**
         * External entities are off: a workbook is data, and a parser that will
         * open a file or a URL named inside one turns a converter into a way to
         * read the private storage of the app running it.
         */
        val builderFactory: DocumentBuilderFactory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setXIncludeAware(false) }
        }
    }
}
