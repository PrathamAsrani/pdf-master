package app.pdfmaster.core.office

import app.pdfmaster.core.model.Cell
import app.pdfmaster.core.model.Workbook
import app.pdfmaster.core.model.Worksheet
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes a [Workbook] as a .xlsx.
 *
 * Numbers are written as numbers. A converted sheet whose figures are all text
 * looks identical and cannot be summed, and being able to sum the column is
 * most of the reason anyone converts a PDF to a spreadsheet in the first place.
 *
 * Text goes in the shared string table rather than inline. Excel accepts both,
 * but a table repeats its labels constantly — the same header down every page
 * of a report — and sharing them is the difference between a small file and one
 * that carries fifty copies of the word "Amount".
 */
class XlsxWriter {

    fun write(workbook: Workbook, file: File) {
        file.outputStream().use { write(workbook, it) }
    }

    fun write(workbook: Workbook, output: OutputStream) {
        val sheets = workbook.sheets.ifEmpty { listOf(Worksheet()) }
        val strings = LinkedHashMap<String, Int>()

        // Built before anything is written: a cell refers to a string by index,
        // so the table has to be complete before the sheets that point into it.
        for (sheet in sheets) {
            for (row in sheet.rows) {
                for (cell in row) {
                    if (cell.number == null && cell.text.isNotEmpty()) {
                        strings.getOrPut(cell.text) { strings.size }
                    }
                }
            }
        }

        ZipOutputStream(output).use { zip ->
            zip.put("[Content_Types].xml", contentTypes(sheets.size))
            zip.put("_rels/.rels", packageRels())
            zip.put("xl/workbook.xml", workbookXml(sheets))
            zip.put("xl/_rels/workbook.xml.rels", workbookRels(sheets.size))
            zip.put("xl/styles.xml", styles())
            zip.put("xl/sharedStrings.xml", sharedStrings(strings))
            sheets.forEachIndexed { index, sheet ->
                zip.put("xl/worksheets/sheet${index + 1}.xml", sheetXml(sheet, strings))
            }
        }
    }

    private fun sheetXml(sheet: Worksheet, strings: Map<String, Int>): String = buildString {
        append(XML_HEADER)
        append("<worksheet xmlns=\"$MAIN_NS\" xmlns:r=\"$REL_NS\">")

        val height = sheet.rows.size
        val width = sheet.columnCount
        if (height > 0 && width > 0) {
            append("<dimension ref=\"A1:${columnName(width - 1)}$height\"/>")
        }
        append("<sheetViews><sheetView workbookViewId=\"0\"/></sheetViews>")
        append("<sheetFormatPr defaultRowHeight=\"15\"/>")

        // Columns wide enough for their contents, capped: a sheet whose columns
        // all need dragging open before it can be read is a poor conversion.
        if (width > 0) {
            append("<cols>")
            for (column in 0 until width) {
                val widest = sheet.rows.maxOfOrNull { it.getOrNull(column)?.text?.length ?: 0 } ?: 0
                val chars = (widest + COLUMN_PADDING).coerceIn(MIN_COLUMN_CHARS, MAX_COLUMN_CHARS)
                append("<col min=\"${column + 1}\" max=\"${column + 1}\" width=\"$chars\" customWidth=\"1\"/>")
            }
            append("</cols>")
        }

        append("<sheetData>")
        sheet.rows.forEachIndexed { rowIndex, row ->
            if (row.all { it.isBlank }) return@forEachIndexed
            append("<row r=\"${rowIndex + 1}\">")
            row.forEachIndexed { columnIndex, cell ->
                if (!cell.isBlank) append(cellXml(cell, rowIndex, columnIndex, strings))
            }
            append("</row>")
        }
        append("</sheetData></worksheet>")
    }

    private fun cellXml(cell: Cell, row: Int, column: Int, strings: Map<String, Int>): String {
        val reference = "${columnName(column)}${row + 1}"
        val style = if (cell.bold) " s=\"1\"" else ""
        val value = cell.number
        return when {
            value != null -> "<c r=\"$reference\"$style><v>${number(value)}</v></c>"
            else -> {
                val index = strings[cell.text] ?: return ""
                "<c r=\"$reference\"$style t=\"s\"><v>$index</v></c>"
            }
        }
    }

    /** Plain decimal: Excel will not read "1.0E9", and a long tail is noise. */
    private fun number(value: Double): String =
        if (value == value.toLong().toDouble() && kotlin.math.abs(value) < 1e15) {
            value.toLong().toString()
        } else {
            java.math.BigDecimal(value).setScale(MAX_DECIMALS, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString()
        }

    /** 0 -> A, 25 -> Z, 26 -> AA. */
    private fun columnName(index: Int): String {
        var remaining = index
        val name = StringBuilder()
        while (true) {
            name.insert(0, ('A' + remaining % 26))
            remaining = remaining / 26 - 1
            if (remaining < 0) break
        }
        return name.toString()
    }

    private fun sharedStrings(strings: Map<String, Int>): String = buildString {
        append(XML_HEADER)
        append("<sst xmlns=\"$MAIN_NS\" count=\"${strings.size}\" uniqueCount=\"${strings.size}\">")
        // Written in index order, because a cell names a string by position.
        for (text in strings.keys) {
            // xml:space matters: Excel trims a shared string otherwise, and a
            // cell of spaces used as a spacer becomes a cell of nothing.
            append("<si><t xml:space=\"preserve\">").append(text.xml()).append("</t></si>")
        }
        append("</sst>")
    }

    private fun workbookXml(sheets: List<Worksheet>): String = buildString {
        append(XML_HEADER)
        append("<workbook xmlns=\"$MAIN_NS\" xmlns:r=\"$REL_NS\"><sheets>")
        sheets.forEachIndexed { index, sheet ->
            append("<sheet name=\"").append(sheetName(sheet.name, index).xml())
            append("\" sheetId=\"${index + 1}\" r:id=\"rId${index + 1}\"/>")
        }
        append("</sheets></workbook>")
    }

    /**
     * A name Excel will accept: at most 31 characters and none of `[]:*?/\`.
     * A workbook with an illegal sheet name does not open at all.
     */
    private fun sheetName(name: String, index: Int): String {
        val cleaned = name.replace(FORBIDDEN, " ").trim().take(MAX_SHEET_NAME)
        return cleaned.ifBlank { "Sheet${index + 1}" }
    }

    private fun contentTypes(sheetCount: Int): String = buildString {
        append(XML_HEADER)
        append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
        append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
        append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
        append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"$CT_WORKBOOK\"/>")
        append("<Override PartName=\"/xl/styles.xml\" ContentType=\"$CT_STYLES\"/>")
        append("<Override PartName=\"/xl/sharedStrings.xml\" ContentType=\"$CT_STRINGS\"/>")
        for (index in 1..sheetCount) {
            append("<Override PartName=\"/xl/worksheets/sheet$index.xml\" ContentType=\"$CT_SHEET\"/>")
        }
        append("</Types>")
    }

    private fun packageRels(): String = XML_HEADER +
        "<Relationships xmlns=\"$PKG_REL_NS\">" +
        "<Relationship Id=\"rId1\" Type=\"$REL_OFFICE_DOCUMENT\" Target=\"xl/workbook.xml\"/>" +
        "</Relationships>"

    private fun workbookRels(sheetCount: Int): String = buildString {
        append(XML_HEADER)
        append("<Relationships xmlns=\"$PKG_REL_NS\">")
        for (index in 1..sheetCount) {
            append("<Relationship Id=\"rId$index\" Type=\"$REL_SHEET\" Target=\"worksheets/sheet$index.xml\"/>")
        }
        append("<Relationship Id=\"rId${sheetCount + 1}\" Type=\"$REL_STYLES\" Target=\"styles.xml\"/>")
        append("<Relationship Id=\"rId${sheetCount + 2}\" Type=\"$REL_STRINGS\" Target=\"sharedStrings.xml\"/>")
        append("</Relationships>")
    }

    /**
     * Two styles: plain, and bold for a header row.
     *
     * The lists Excel demands are all present even where one entry would do —
     * `cellStyleXfs` must exist before `cellXfs` can index into it, and a file
     * missing either is one Excel offers to repair.
     */
    private fun styles(): String = XML_HEADER +
        "<styleSheet xmlns=\"$MAIN_NS\">" +
        "<fonts count=\"2\">" +
        "<font><sz val=\"11\"/><name val=\"Calibri\"/></font>" +
        "<font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font>" +
        "</fonts>" +
        "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill>" +
        "<fill><patternFill patternType=\"gray125\"/></fill></fills>" +
        "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>" +
        "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
        "<cellXfs count=\"2\">" +
        "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>" +
        "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>" +
        "</cellXfs>" +
        "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>" +
        "</styleSheet>"

    private fun ZipOutputStream.put(name: String, text: String) {
        putNextEntry(ZipEntry(name))
        write(text.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private fun String.xml(): String = buildString(length) {
        for (character in this@xml) {
            when (character) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                // Codepoints XML 1.0 cannot carry. Dropped rather than written,
                // because one of them makes the whole part unreadable.
                in ' '..'', '', '', in ''..'' -> Unit
                else -> append(character)
            }
        }
    }

    private companion object {
        const val XML_HEADER = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
        const val MAIN_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
        const val REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        const val PKG_REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"

        const val REL_OFFICE_DOCUMENT = "$REL_NS/officeDocument"
        const val REL_SHEET = "$REL_NS/worksheet"
        const val REL_STYLES = "$REL_NS/styles"
        const val REL_STRINGS = "$REL_NS/sharedStrings"

        const val CT_BASE = "application/vnd.openxmlformats-officedocument.spreadsheetml"
        const val CT_WORKBOOK = "$CT_BASE.sheet.main+xml"
        const val CT_SHEET = "$CT_BASE.worksheet+xml"
        const val CT_STYLES = "$CT_BASE.styles+xml"
        const val CT_STRINGS = "$CT_BASE.sharedStrings+xml"

        /** Excel's own limit; a longer name makes the workbook unopenable. */
        const val MAX_SHEET_NAME = 31
        val FORBIDDEN = Regex("[\\[\\]:*?/\\\\]")

        const val COLUMN_PADDING = 2
        const val MIN_COLUMN_CHARS = 8
        const val MAX_COLUMN_CHARS = 60
        const val MAX_DECIMALS = 10
    }
}
