package app.pdfmaster.core.office

import app.pdfmaster.core.model.Cell
import app.pdfmaster.core.model.DocumentFormat
import app.pdfmaster.core.model.Workbook
import app.pdfmaster.core.model.Worksheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Reading and writing Excel.
 *
 * The failures worth guarding against here are all quiet ones: a sheet that
 * opens and has every value one column to the left, a column of figures that
 * looks right and cannot be summed, a date that arrives as a five-digit
 * integer. None of them looks like an error.
 */
class SpreadsheetTest {

    private fun roundTrip(workbook: Workbook): Workbook {
        val bytes = ByteArrayOutputStream().also { XlsxWriter().write(workbook, it) }.toByteArray()
        return XlsxReader().read(bytes.inputStream())
    }

    private fun partsOf(workbook: Workbook): Set<String> {
        val bytes = ByteArrayOutputStream().also { XlsxWriter().write(workbook, it) }.toByteArray()
        val names = mutableSetOf<String>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                names += entry.name
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return names
    }

    private fun sheet(vararg rows: List<String>) = Worksheet(
        name = "Data",
        rows = rows.map { row -> row.map { Cell.of(it) } },
    )

    @Test
    fun `every part Excel insists on is written`() {
        val parts = partsOf(Workbook(sheets = listOf(sheet(listOf("A")))))

        for (required in listOf(
            "[Content_Types].xml",
            "_rels/.rels",
            "xl/workbook.xml",
            "xl/_rels/workbook.xml.rels",
            "xl/styles.xml",
            "xl/sharedStrings.xml",
            "xl/worksheets/sheet1.xml",
        )) {
            assertTrue("$required is missing", required in parts)
        }
    }

    @Test
    fun `a workbook survives being written and read again`() {
        val original = Workbook(
            sheets = listOf(
                sheet(listOf("Region", "Q1"), listOf("North", "1200"), listOf("South", "980")),
                Worksheet(name = "Notes", rows = listOf(listOf(Cell.of("Anything")))),
            )
        )
        val again = roundTrip(original)

        assertEquals(2, again.sheets.size)
        assertEquals("Data", again.sheets[0].name)
        assertEquals("Notes", again.sheets[1].name)
        assertEquals("North", again.sheets[0].rows[1][0].text)
        assertEquals(1200.0, again.sheets[0].rows[1][1].number!!, 0.001)
    }

    @Test
    fun `numbers come back as numbers, so the column can be totalled`() {
        val again = roundTrip(Workbook(sheets = listOf(sheet(listOf("1200", "-4.5", "0.000125")))))
        val row = again.sheets.single().rows.single()

        assertEquals(1200.0, row[0].number!!, 0.0001)
        assertEquals(-4.5, row[1].number!!, 0.0001)
        assertEquals(0.000125, row[2].number!!, 1e-9)
    }

    @Test
    fun `a number written small does not come back in scientific notation`() {
        val again = roundTrip(Workbook(sheets = listOf(sheet(listOf("0.000125")))))
        assertEquals("0.000125", again.sheets.single().rows.single().single().text)
    }

    @Test
    fun `a figure with thousands separators becomes a number, not a string`() {
        // The Indian grouping as well as the Western one: both appear in the
        // documents this app converts, and a column of either is useless as text.
        assertEquals(433335.0, Cell.of("4,33,335").number!!, 0.001)
        assertEquals(1234567.0, Cell.of("1,234,567").number!!, 0.001)
        assertEquals(350.0, Cell.of("₹ 350").number!!, 0.001)
    }

    @Test
    fun `anything that is not a number keeps its text and no value`() {
        assertNull(Cell.of("North").number)
        assertNull(Cell.of("").number)
        assertNull(Cell.of("12 August").number)
        assertNull(Cell.of("-").number)
        assertEquals("North", Cell.of("North").text)
    }

    @Test
    fun `a gap in a row is kept, so values stay in their own columns`() {
        // A sheet names cells by reference and omits the empty ones. Read in
        // document order instead, every value after a gap shifts left — the
        // classic way a converted sheet ends up plausible and wrong.
        val xlsx = handBuilt(
            """<row r="1"><c r="A1" t="inlineStr"><is><t>left</t></is></c>""" +
                """<c r="D1" t="inlineStr"><is><t>right</t></is></c></row>"""
        )
        val row = XlsxReader().read(xlsx.inputStream()).sheets.single().rows.single()

        assertEquals(4, row.size)
        assertEquals("left", row[0].text)
        assertTrue(row[1].isBlank)
        assertTrue(row[2].isBlank)
        assertEquals("right", row[3].text)
    }

    @Test
    fun `a formula's cached value is read and the formula is not`() {
        val xlsx = handBuilt("""<row r="1"><c r="A1"><f>B1+C1</f><v>4260</v></c></row>""")
        val cell = XlsxReader().read(xlsx.inputStream()).sheets.single().rows.single().single()

        assertEquals(4260.0, cell.number!!, 0.001)
        assertFalse("the formula itself must not arrive as text", cell.text.contains("+"))
    }

    // ---- dates, and the bug the format requires -----------------------------

    @Test
    fun `a date-formatted number is read as a date, not a five-digit integer`() {
        // Style 0 uses numFmtId 14, which is Excel's built-in short date.
        val xlsx = handBuilt("""<row r="1"><c r="A1" s="0"><v>46217</v></c></row>""", dateStyle = true)
        val cell = XlsxReader().read(xlsx.inputStream()).sheets.single().rows.single().single()

        assertEquals("14/07/2026", cell.text)
        assertNull("a date is not a quantity to total", cell.number)
    }

    @Test
    fun `Excel's 1900 leap year bug is reproduced, because the format requires it`() {
        // Serial 61 is 1 March 1900. Without the bug it would read 2 March.
        val xlsx = handBuilt("""<row r="1"><c r="A1" s="0"><v>61</v></c></row>""", dateStyle = true)
        assertEquals(
            "01/03/1900",
            XlsxReader().read(xlsx.inputStream()).sheets.single().rows.single().single().text,
        )
    }

    @Test
    fun `a number with no date format stays a number`() {
        val xlsx = handBuilt("""<row r="1"><c r="A1" s="0"><v>46217</v></c></row>""", dateStyle = false)
        val cell = XlsxReader().read(xlsx.inputStream()).sheets.single().rows.single().single()

        assertEquals(46217.0, cell.number!!, 0.001)
    }

    // ---- names, limits and the other formats --------------------------------

    @Test
    fun `a sheet name Excel would refuse is cleaned rather than written`() {
        val long = "A".repeat(80)
        val again = roundTrip(
            Workbook(sheets = listOf(Worksheet(name = "Bad/Name:Here*", rows = listOf(listOf(Cell.of("x")))),
                Worksheet(name = long, rows = listOf(listOf(Cell.of("y"))))))
        )
        assertFalse(again.sheets[0].name.any { it in "[]:*?/\\" })
        assertTrue("31 characters is Excel's limit", again.sheets[1].name.length <= 31)
    }

    @Test
    fun `an xlsx is recognised from its bytes, not its name`() {
        val bytes = ByteArrayOutputStream()
            .also { XlsxWriter().write(Workbook(sheets = listOf(sheet(listOf("A")))), it) }
            .toByteArray()

        // .docx, .pptx and .xlsx are all zips starting "PK".
        assertEquals(DocumentFormat.XLSX, DocumentFormat.sniff(bytes, null))
        assertEquals(DocumentFormat.XLSX, DocumentFormat.sniff(bytes, "book.docx"))
    }

    @Test
    fun `an empty workbook still writes a file that opens`() {
        assertTrue("xl/worksheets/sheet1.xml" in partsOf(Workbook()))
    }

    @Test
    fun `text that XML cannot carry is dropped rather than breaking the file`() {
        val again = roundTrip(Workbook(sheets = listOf(sheet(listOf("a b & <c>")))))
        assertEquals("ab & <c>", again.sheets.single().rows.single().single().text)
    }

    @Test
    fun `columns past Z are named and read back correctly`() {
        // 30 columns reaches AD, where a one-letter scheme would collide.
        val wide = (0 until 30).map { Cell.of("v$it") }
        val again = roundTrip(Workbook(sheets = listOf(Worksheet(name = "Wide", rows = listOf(wide)))))
        val row = again.sheets.single().rows.single()

        assertEquals(30, row.size)
        assertEquals("v0", row[0].text)
        assertEquals("v29", row[29].text)
    }

    /** One sheet holding [rows], with a styles part that may make style 0 a date. */
    private fun handBuilt(rows: String, dateStyle: Boolean = false): ByteArray {
        val numberFormat = if (dateStyle) "14" else "0"
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, text: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            put(
                "[Content_Types].xml",
                """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""" +
                    """<Default Extension="xml" ContentType="application/xml"/></Types>""",
            )
            put(
                "xl/workbook.xml",
                """<workbook xmlns="$MAIN" xmlns:r="$REL"><sheets>""" +
                    """<sheet name="Data" sheetId="1" r:id="rId1"/></sheets></workbook>""",
            )
            put(
                "xl/_rels/workbook.xml.rels",
                """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
                    """<Relationship Id="rId1" Type="$REL/worksheet" Target="worksheets/sheet1.xml"/>""" +
                    """</Relationships>""",
            )
            put(
                "xl/styles.xml",
                """<styleSheet xmlns="$MAIN"><cellXfs count="1">""" +
                    """<xf numFmtId="$numberFormat" fontId="0"/></cellXfs></styleSheet>""",
            )
            put("xl/worksheets/sheet1.xml", """<worksheet xmlns="$MAIN"><sheetData>$rows</sheetData></worksheet>""")
        }
        return out.toByteArray()
    }

    private companion object {
        const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
        const val REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    }
}
