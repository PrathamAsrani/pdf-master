package app.pdfmaster.core.office

import app.pdfmaster.core.model.Cell
import app.pdfmaster.core.model.Workbook
import app.pdfmaster.core.model.Worksheet
import app.pdfmaster.core.office.SpreadsheetReader.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/** Telling a spreadsheet from everything else, by its bytes. */
class SpreadsheetReaderTest {

    private val xlsx: ByteArray = ByteArrayOutputStream().also {
        XlsxWriter().write(Workbook(sheets = listOf(Worksheet(rows = listOf(listOf(Cell.of("hi")))))), it)
    }.toByteArray()

    private val docx: ByteArray = requireNotNull(javaClass.getResourceAsStream("/sample.docx")).use { it.readBytes() }
    private val doc: ByteArray = requireNotNull(javaClass.getResourceAsStream("/sample.doc")).use { it.readBytes() }

    @Test
    fun `an xlsx is an xlsx whatever it is called`() {
        assertEquals(Kind.XLSX, SpreadsheetReader.detect(xlsx, "report.xlsx"))
        assertEquals(Kind.XLSX, SpreadsheetReader.detect(xlsx, "report.csv"))
        assertEquals(Kind.XLSX, SpreadsheetReader.detect(xlsx, null))
        assertEquals("hi", SpreadsheetReader().read(xlsx, "r.xlsx").sheets.single().rows[0][0].text)
    }

    @Test
    fun `text is delimited, whatever the extension`() {
        assertEquals(Kind.DELIMITED, SpreadsheetReader.detect("a,b\n1,2".toByteArray(), "data.csv"))
        assertEquals(Kind.DELIMITED, SpreadsheetReader.detect("a\tb".toByteArray(), "data.txt"))
        assertEquals(Kind.DELIMITED, SpreadsheetReader.detect(ByteArray(0), "empty.csv"))
        val utf16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "a,b".toByteArray(Charsets.UTF_16LE)
        assertEquals(Kind.DELIMITED, SpreadsheetReader.detect(utf16, "u.csv"))
    }

    @Test
    fun `a legacy xls is recognised and explained`() {
        val ole = doc.copyOf(512)
        assertEquals(Kind.LEGACY_XLS, SpreadsheetReader.detect(ole, "old.xls"))
        val message = runCatching { SpreadsheetReader().read(ole, "old.xls") }.exceptionOrNull()?.message.orEmpty()
        assertTrue(message.contains(".xlsx"))
    }

    @Test
    fun `Word, PDF and binary files are not sheets`() {
        assertEquals(Kind.NOT_A_SHEET, SpreadsheetReader.detect(docx, "letter.docx"))
        assertEquals(Kind.NOT_A_SHEET, SpreadsheetReader.detect(doc, "letter.doc"))
        assertEquals(Kind.NOT_A_SHEET, SpreadsheetReader.detect("%PDF-1.4".toByteArray(), "x.csv"))
        assertEquals(Kind.NOT_A_SHEET, SpreadsheetReader.detect(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 0, 0), "x.png"))
        assertTrue(runCatching { SpreadsheetReader().read(docx, "x.docx") }.exceptionOrNull() is OfficeFormatException)
    }
}
