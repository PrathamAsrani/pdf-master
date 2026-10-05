package app.pdfmaster.core.office

import app.pdfmaster.core.model.CellRange
import app.pdfmaster.core.model.HorizontalAlign
import app.pdfmaster.core.model.VerticalAlign
import app.pdfmaster.core.model.Workbook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Reading a workbook the way it looks, not only what it holds. Each workbook
 * is built part by part, so a test states exactly the XML Excel would write.
 */
class XlsxFormattingTest {

    private val styles = """
        <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
          <numFmts count="2">
            <numFmt numFmtId="164" formatCode="[${'$'}₹-4009]#,##0.00"/>
            <numFmt numFmtId="165" formatCode="#,##0;[Red]-#,##0"/>
          </numFmts>
          <fonts count="4">
            <font><sz val="11"/><name val="Calibri"/></font>
            <font><b/><sz val="14"/><color rgb="FFFFFFFF"/></font>
            <font><i/><u/><strike/><color theme="4" tint="-0.25"/></font>
            <font><b val="0"/><color indexed="10"/></font>
          </fonts>
          <fills count="3">
            <fill><patternFill patternType="none"/></fill>
            <fill><patternFill patternType="gray125"/></fill>
            <fill><patternFill patternType="solid"><fgColor theme="4"/></patternFill></fill>
          </fills>
          <borders count="2">
            <border/>
            <border><left style="thin"/><right style="thin"><color rgb="FF00FF00"/></right><top/><bottom style="medium"><color indexed="64"/></bottom></border>
          </borders>
          <cellXfs count="8">
            <xf numFmtId="0" fontId="0" fillId="0" borderId="0"/>
            <xf numFmtId="0" fontId="1" fillId="2" borderId="0"><alignment horizontal="center" vertical="center" wrapText="1"/></xf>
            <xf numFmtId="164" fontId="0" fillId="0" borderId="0"/>
            <xf numFmtId="10" fontId="0" fillId="0" borderId="0"/>
            <xf numFmtId="14" fontId="0" fillId="0" borderId="0"/>
            <xf numFmtId="165" fontId="2" fillId="0" borderId="1"><alignment horizontal="right" vertical="top"/></xf>
            <xf numFmtId="49" fontId="3" fillId="0" borderId="0"/>
            <xf numFmtId="0" fontId="0" fillId="2" borderId="1"/>
          </cellXfs>
        </styleSheet>
    """.trimIndent()

    private val theme = """
        <a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><a:themeElements><a:clrScheme name="T">
          <a:dk1><a:sysClr val="windowText" lastClr="000000"/></a:dk1>
          <a:lt1><a:sysClr val="window" lastClr="FFFFFF"/></a:lt1>
          <a:dk2><a:srgbClr val="1F2A44"/></a:dk2><a:lt2><a:srgbClr val="EEEEEE"/></a:lt2>
          <a:accent1><a:srgbClr val="2E75B6"/></a:accent1><a:accent2><a:srgbClr val="C00000"/></a:accent2>
          <a:accent3><a:srgbClr val="A5A5A5"/></a:accent3><a:accent4><a:srgbClr val="FFC000"/></a:accent4>
          <a:accent5><a:srgbClr val="5B9BD5"/></a:accent5><a:accent6><a:srgbClr val="70AD47"/></a:accent6>
          <a:hlink><a:srgbClr val="0563C1"/></a:hlink><a:folHlink><a:srgbClr val="954F72"/></a:folHlink>
        </a:clrScheme></a:themeElements></a:theme>
    """.trimIndent()

    private fun sheetXml(body: String, extras: String = "", before: String = "") = """
        <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
          $before
          <sheetData>$body</sheetData>
          $extras
        </worksheet>
    """.trimIndent()

    private fun workbook(
        vararg sheets: Pair<String, String>,
        workbookPr: String = "",
        bookViews: String = "",
        states: Map<String, String> = emptyMap(),
        strings: List<String> = listOf("Header", "Plain"),
        withStyles: Boolean = true,
    ): Workbook {
        val parts = linkedMapOf<String, String>()
        val sheetEntries = sheets.mapIndexed { i, (name, _) ->
            val state = states[name]?.let { " state=\"$it\"" } ?: ""
            "<sheet name=\"$name\" sheetId=\"${i + 1}\"$state r:id=\"rId${i + 1}\"/>"
        }.joinToString("")
        parts["xl/workbook.xml"] = """
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              $workbookPr $bookViews <sheets>$sheetEntries</sheets></workbook>
        """.trimIndent()
        parts["xl/_rels/workbook.xml.rels"] = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            sheets.indices.joinToString("") { "<Relationship Id=\"rId${it + 1}\" Target=\"worksheets/sheet${it + 1}.xml\"/>" } +
            "</Relationships>"
        sheets.forEachIndexed { i, (_, xml) -> parts["xl/worksheets/sheet${i + 1}.xml"] = xml }
        parts["xl/sharedStrings.xml"] = "<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
            strings.joinToString("") { "<si><t>$it</t></si>" } + "</sst>"
        if (withStyles) {
            parts["xl/styles.xml"] = styles
            parts["xl/theme/theme1.xml"] = theme
        }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            parts.forEach { (name, xml) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(xml.toByteArray()); zip.closeEntry()
            }
        }
        return XlsxReader().read(out.toByteArray().inputStream())
    }

    private fun one(body: String, extras: String = "", before: String = "") =
        workbook("S" to sheetXml(body, extras, before)).sheets.single()

    @Test
    fun `fonts, fills and alignment come through, theme colours resolved`() {
        val cell = one("""<row r="1"><c r="A1" t="s" s="1"><v>0</v></c></row>""").rows[0][0]
        assertEquals("Header", cell.text)
        assertTrue(cell.bold)
        assertEquals(0xFFFFFF, cell.style.textColor)
        assertEquals(0x2E75B6, cell.style.fillColor) // theme 4 = accent1
        assertEquals(14f, cell.style.sizePt)
        assertEquals(HorizontalAlign.CENTER, cell.style.horizontal)
        assertEquals(VerticalAlign.CENTER, cell.style.vertical)
        assertTrue(cell.style.wrap)
    }

    @Test
    fun `italic, underline, strike and a tinted theme colour`() {
        val cell = one("""<row r="1"><c r="A1" s="5"><v>12</v></c></row>""").rows[0][0]
        assertTrue(cell.style.italic && cell.style.underline && cell.style.strike)
        // accent1 2E75B6 darkened by 25%.
        assertEquals(ExcelPalette.tint(0x2E75B6, -0.25), cell.style.textColor)
        assertEquals(HorizontalAlign.RIGHT, cell.style.horizontal)
        assertEquals(VerticalAlign.TOP, cell.style.vertical)
    }

    @Test
    fun `borders by side, with their colours`() {
        val style = one("""<row r="1"><c r="A1" s="5"><v>1</v></c></row>""").rows[0][0].style
        assertEquals(0x000000, style.borderLeft)
        assertEquals(0x00FF00, style.borderRight)
        assertNull(style.borderTop)
        assertEquals(0x000000, style.borderBottom) // indexed 64 = system foreground
    }

    @Test
    fun `b val=0 turns bold off, and an indexed colour is read`() {
        val cell = one("""<row r="1"><c r="A1" t="s" s="6"><v>1</v></c></row>""").rows[0][0]
        assertFalse(cell.bold)
        assertEquals(0xFF0000, cell.style.textColor)
    }

    @Test
    fun `a pattern-less fill is no fill, and default black text is left as default`() {
        val cell = one("""<row r="1"><c r="A1"><v>1</v></c></row>""").rows[0][0]
        assertNull(cell.style.fillColor)
        assertNull(cell.style.textColor)
        assertTrue(cell.style.isPlain)
    }

    @Test
    fun `numbers are shown through their formats and keep their values`() {
        val row = one(
            """<row r="1"><c r="A1" s="2"><v>1234.5</v></c><c r="B1" s="3"><v>0.125</v></c><c r="C1" s="4"><v>46217</v></c><c r="D1" s="5"><v>-1500</v></c></row>""",
        ).rows[0]
        assertEquals("₹1,234.50", row[0].text)
        assertEquals(1234.5, row[0].number!!, 0.0)
        assertEquals("12.50%", row[1].text)
        assertEquals("14/07/2026", row[2].text)
        assertNull("a date keeps only its text", row[2].number)
        assertEquals("-1,500", row[3].text)
        assertEquals("[Red] in the format wins over the font colour", 0xFF0000, row[3].style.textColor)
    }

    @Test
    fun `General numbers, booleans, errors and formula results`() {
        val row = one(
            """<row r="1"><c r="A1"><v>0.1</v></c><c r="B1" t="b"><v>1</v></c><c r="C1" t="e"><v>#DIV/0!</v></c><c r="D1" t="str"><f>A1&amp;"x"</f><v>0.1x</v></c><c r="E1"><f>1/3</f><v>0.333333333333333</v></c></row>""",
        ).rows[0]
        assertEquals(listOf("0.1", "TRUE", "#DIV/0!", "0.1x", "0.333333333"), row.map { it.text })
    }

    @Test
    fun `inline strings, including rich runs, are read`() {
        val row = one(
            """<row r="1"><c r="A1" t="inlineStr"><is><t>Hello</t></is></c><c r="B1" t="inlineStr"><is><r><t>Two </t></r><r><rPr><b/></rPr><t>runs</t></r></is></c></row>""",
        ).rows[0]
        assertEquals(listOf("Hello", "Two runs"), row.map { it.text })
    }

    @Test
    fun `the text section of a format applies to strings`() {
        val cell = one("""<row r="1"><c r="A1" t="s" s="6"><v>1</v></c></row>""").rows[0][0]
        assertEquals("Plain", cell.text) // format 49 is "@"
    }

    @Test
    fun `an empty but styled cell is kept, an empty plain one is not`() {
        val row = one("""<row r="1"><c r="A1" s="7"/><c r="B1"/><c r="C1"><v>1</v></c></row>""").rows[0]
        assertEquals(0x2E75B6, row[0].style.fillColor)
        assertEquals("", row[0].text)
        assertTrue(row[1].style.isPlain)
        assertEquals("1", row[2].text)
    }

    @Test
    fun `gaps keep values in their own columns and rows`() {
        val rows = one("""<row r="2"><c r="C2"><v>5</v></c></row><row r="4"><c r="A4"><v>7</v></c></row>""").rows
        assertEquals(4, rows.size)
        assertTrue(rows[0].isEmpty())
        assertEquals("5", rows[1][2].text)
        assertEquals("", rows[1][0].text)
        assertEquals("7", rows[3][0].text)
    }

    @Test
    fun `cells without references follow on from the one before`() {
        val row = one("""<row r="1"><c><v>1</v></c><c><v>2</v></c><c r="E1"><v>5</v></c><c><v>6</v></c></row>""").rows[0]
        assertEquals(listOf("1", "2", "", "", "5", "6"), row.map { it.text })
    }

    @Test
    fun `column widths, row heights and hidden rows and columns`() {
        val layout = one(
            body = """<row r="1" ht="30" customHeight="1"><c r="A1"><v>1</v></c></row><row r="3" hidden="1"><c r="A3"><v>3</v></c></row>""",
            before = """<sheetFormatPr defaultRowHeight="16" defaultColWidth="10"/><cols><col min="1" max="1" width="25.5" customWidth="1"/><col min="2" max="4" width="3"/><col min="5" max="5" hidden="1"/></cols>""",
        ).layout
        assertEquals(25.5f, layout.columnWidths[0])
        assertEquals(3f, layout.columnWidths[1])
        assertEquals(3f, layout.columnWidths[3])
        assertEquals(setOf(4), layout.hiddenColumns)
        assertEquals(30f, layout.rowHeights[0])
        assertEquals(setOf(2), layout.hiddenRows)
        assertEquals(16f, layout.defaultRowHeight)
        assertEquals(10f, layout.defaultColumnWidth)
    }

    @Test
    fun `a col span covering the whole sheet does not allocate every column`() {
        val layout = one("<row r=\"1\"><c r=\"A1\"><v>1</v></c></row>", before = """<cols><col min="1" max="16384" width="9"/></cols>""").layout
        assertTrue(layout.columnWidths.size <= 1025)
    }

    @Test
    fun `merged cells and frozen panes`() {
        val layout = one(
            body = """<row r="1"><c r="A1"><v>1</v></c></row>""",
            before = """<sheetViews><sheetView workbookViewId="0" showGridLines="0"><pane xSplit="1" ySplit="2" topLeftCell="B3" state="frozen"/></sheetView></sheetViews>""",
            extras = """<mergeCells count="2"><mergeCell ref="A1:C1"/><mergeCell ref="${'$'}B${'$'}3:B4"/></mergeCells>""",
        ).layout
        assertEquals(listOf(CellRange(0, 0, 0, 2), CellRange(2, 1, 3, 1)), layout.merges)
        assertEquals(2, layout.frozenRows)
        assertEquals(1, layout.frozenColumns)
        assertFalse(layout.showGridLines)
    }

    @Test
    fun `a split that is not frozen freezes nothing`() {
        val layout = one(
            body = "<row r=\"1\"><c r=\"A1\"><v>1</v></c></row>",
            before = """<sheetViews><sheetView workbookViewId="0"><pane xSplit="2000" ySplit="1000" state="split"/></sheetView></sheetViews>""",
        ).layout
        assertEquals(0, layout.frozenRows)
        assertEquals(0, layout.frozenColumns)
        assertTrue(layout.showGridLines)
    }

    @Test
    fun `the 1904 date system is honoured`() {
        val book = workbook(
            "S" to sheetXml("""<row r="1"><c r="A1" s="4"><v>0</v></c></row>"""),
            workbookPr = "<workbookPr date1904=\"1\"/>",
        )
        assertEquals("01/01/1904", book.sheets.single().rows[0][0].text)
    }

    @Test
    fun `hidden sheets are left out and the active tab is counted among those shown`() {
        val body = "<row r=\"1\"><c r=\"A1\"><v>1</v></c></row>"
        val book = workbook(
            "One" to sheetXml(body), "Secret" to sheetXml(body), "Three" to sheetXml(body),
            states = mapOf("Secret" to "hidden"),
            bookViews = "<bookViews><workbookView activeTab=\"2\"/></bookViews>",
        )
        assertEquals(listOf("One", "Three"), book.sheets.map { it.name })
        assertEquals(1, book.activeSheet)
    }

    @Test
    fun `a workbook with no styles or theme still reads, plainly`() {
        val book = workbook("S" to sheetXml("""<row r="1"><c r="A1" s="3"><v>0.5</v></c></row>"""), withStyles = false)
        assertEquals("0.5", book.sheets.single().rows[0][0].text)
    }

    @Test
    fun `a damaged sheet is reported as damaged`() {
        val error = runCatching { workbook("S" to "<worksheet><sheetData><row>") }.exceptionOrNull()
        assertTrue(error is OfficeFormatException)
    }

    @Test
    fun `a document type declaration is refused, so no entity can be expanded`() {
        val evil = """<?xml version="1.0"?><!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>&e;</t></is></c></row></sheetData></worksheet>"""
        val error = runCatching { workbook("S" to evil) }.exceptionOrNull()
        assertTrue(error is OfficeFormatException)
    }

    @Test
    fun `theme slots 0 to 3 swap light and dark, as Excel numbers them`() {
        val scheme = listOf(0x111111, 0xEEEEEE, 0x222222, 0xDDDDDD, 0x4472C4)
        assertEquals(0xEEEEEE, ExcelPalette.theme(0, scheme))
        assertEquals(0x111111, ExcelPalette.theme(1, scheme))
        assertEquals(0xDDDDDD, ExcelPalette.theme(2, scheme))
        assertEquals(0x222222, ExcelPalette.theme(3, scheme))
        assertEquals(0x4472C4, ExcelPalette.theme(4, scheme))
        assertNull(ExcelPalette.theme(40, scheme))
    }

    @Test
    fun `tint lightens toward white and darkens toward black`() {
        assertEquals(0x2E75B6, ExcelPalette.tint(0x2E75B6, 0.0))
        assertEquals(0xFFFFFF, ExcelPalette.tint(0x2E75B6, 1.0))
        assertEquals(0x000000, ExcelPalette.tint(0x2E75B6, -1.0))
        val lighter = ExcelPalette.tint(0x808080, 0.5)
        assertEquals(0xC0C0C0, lighter)
        assertEquals(0x404040, ExcelPalette.tint(0x808080, -0.5))
    }
}
