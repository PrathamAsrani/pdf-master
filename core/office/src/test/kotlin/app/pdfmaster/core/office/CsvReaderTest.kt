package app.pdfmaster.core.office

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** CSV and TSV, one habit of the format per test. */
class CsvReaderTest {

    private fun rows(text: String, name: String? = "data.csv") =
        CsvReader().read(text.toByteArray(Charsets.UTF_8), name).sheets.single().rows.map { row -> row.map { it.text } }

    private fun rowsOf(bytes: ByteArray) = CsvReader().read(bytes, "x.csv").sheets.single().rows.map { r -> r.map { it.text } }

    @Test
    fun `plain comma separated rows`() {
        assertEquals(listOf(listOf("a", "b", "c"), listOf("1", "2", "3")), rows("a,b,c\n1,2,3\n"))
    }

    @Test
    fun `the last line needs no line break`() {
        assertEquals(listOf(listOf("a", "b"), listOf("1", "2")), rows("a,b\n1,2"))
    }

    @Test
    fun `CRLF, LF and a lone CR all end a row`() {
        val expected = listOf(listOf("a", "b"), listOf("1", "2"), listOf("3", "4"))
        assertEquals(expected, rows("a,b\r\n1,2\r\n3,4\r\n"))
        assertEquals(expected, rows("a,b\r1,2\r3,4"))
        assertEquals(expected, rows("a,b\n1,2\r\n3,4"))
    }

    @Test
    fun `quoted fields hold delimiters, doubled quotes and line breaks`() {
        val r = rows("name,note\n\"Rao, Asha\",\"said \"\"hi\"\"\"\n\"two\nlines\",x\n")
        assertEquals("Rao, Asha", r[1][0])
        assertEquals("said \"hi\"", r[1][1])
        assertEquals("two\nlines", r[2][0])
        assertEquals(3, r.size)
    }

    @Test
    fun `a quote inside an unquoted field is just a character`() {
        assertEquals(listOf(listOf("5\" pipe", "x")), rows("5\" pipe,x"))
    }

    @Test
    fun `empty fields and ragged rows are kept as they are`() {
        val r = rows("a,,c\n1\n,,\n")
        assertEquals(listOf("a", "", "c"), r[0])
        assertEquals(listOf("1"), r[1])
        assertEquals(listOf("", "", ""), r[2])
    }

    @Test
    fun `an empty quoted field at the end of the file is a field`() {
        assertEquals(listOf(listOf("a", "")), rows("a,\"\""))
    }

    @Test
    fun `semicolon, tab and pipe are guessed`() {
        assertEquals(listOf(listOf("a", "b"), listOf("1,5", "2,5")), rows("a;b\n1,5;2,5\n"))
        assertEquals(listOf(listOf("a", "b"), listOf("1", "2")), rows("a\tb\n1\t2\n", "data.txt"))
        assertEquals(listOf(listOf("a", "b"), listOf("1", "2")), rows("a|b\n1|2\n"))
    }

    @Test
    fun `the guess prefers the delimiter that splits rows consistently`() {
        // Commas appear in the text, but only semicolons split every row in two.
        assertEquals(';', CsvReader.guessDelimiter("name;city\nRao, Asha;Pune\nKhan, Z;Delhi\n"))
        assertEquals(',', CsvReader.guessDelimiter("one line with no delimiter"))
        assertEquals(',', CsvReader.guessDelimiter(""))
    }

    @Test
    fun `a tsv file is split on tabs whatever it contains`() {
        assertEquals(listOf(listOf("a,b", "c")), rows("a,b\tc", "data.tsv"))
    }

    @Test
    fun `a UTF-8 byte order mark is not data`() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "name,₹\nA,1".toByteArray()
        assertEquals("name", rowsOf(bytes)[0][0])
        assertEquals("₹", rowsOf(bytes)[0][1])
    }

    @Test
    fun `UTF-16 with a byte order mark is decoded`() {
        val le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "a\tनमस्ते\n1\t2".toByteArray(Charsets.UTF_16LE)
        assertEquals(listOf("a", "नमस्ते"), rowsOf(le)[0])
        val be = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "a,b".toByteArray(Charsets.UTF_16BE)
        assertEquals(listOf("a", "b"), rowsOf(be)[0])
    }

    @Test
    fun `bytes that are not UTF-8 are read as Windows-1252`() {
        // "café" with é as the single byte 0xE9, as old Excel on Windows saved it.
        val bytes = byteArrayOf('c'.code.toByte(), 'a'.code.toByte(), 'f'.code.toByte(), 0xE9.toByte(), ','.code.toByte(), '1'.code.toByte())
        assertEquals(listOf("café", "1"), rowsOf(bytes)[0])
    }

    @Test
    fun `an unclosed quote keeps the rest in one cell and says so`() {
        val book = CsvReader().read("a,\"b\nc,d".toByteArray(), "x.csv")
        assertEquals(listOf("a", "b\nc,d"), book.sheets.single().rows.single().map { it.text })
        assertTrue(book.notes.single().contains("never closed"))
    }

    @Test
    fun `numbers are recognised for alignment but shown as written`() {
        val cells = CsvReader().read("id,amount\n007,\"1,234.50\"\n".toByteArray(), "x.csv").sheets.single().rows[1]
        assertEquals("007", cells[0].text)
        assertEquals(7.0, cells[0].number!!, 0.0)
        assertEquals("1,234.50", cells[1].text)
        assertEquals(1234.5, cells[1].number!!, 0.001)
    }

    @Test
    fun `a row of words over rows of numbers is a header, bold and frozen`() {
        val sheet = CsvReader().read("item,qty\npen,3\nink,5\n".toByteArray(), "x.csv").sheets.single()
        assertTrue(sheet.rows[0].all { it.bold })
        assertFalse(sheet.rows[1].any { it.bold })
        assertEquals(1, sheet.layout.frozenRows)
    }

    @Test
    fun `no header is invented for words alone, numbers first, or a blank title`() {
        assertFalse(CsvReader.looksLikeHeader(listOf(listOf("a", "b"), listOf("c", "d"))))
        assertFalse(CsvReader.looksLikeHeader(listOf(listOf("2024", "b"), listOf("1", "2"))))
        assertFalse(CsvReader.looksLikeHeader(listOf(listOf("name", ""), listOf("x", "2"))))
        assertFalse(CsvReader.looksLikeHeader(listOf(listOf("only"))))
        val sheet = CsvReader().read("a,b\nc,d".toByteArray(), "x.csv").sheets.single()
        assertEquals(0, sheet.layout.frozenRows)
    }

    @Test
    fun `columns are as wide as their longest value, within limits`() {
        val widths = CsvReader.estimateWidths(listOf(listOf("id", "a very long description of the thing"), listOf("1", "x")))
        assertEquals(4f, widths[0]!!, 0f)
        assertEquals(37f, widths[1]!!, 0f)
        assertEquals(50f, CsvReader.estimateWidths(listOf(listOf("x".repeat(400))))[0]!!, 0f)
    }

    @Test
    fun `the sheet is named after the file`() {
        assertEquals("sales", CsvReader().read("a".toByteArray(), "sales.csv").sheets.single().name)
        assertEquals("Sheet1", CsvReader().read("a".toByteArray(), null).sheets.single().name)
    }

    @Test
    fun `an empty file is an empty sheet, not an error`() {
        val book = CsvReader().read(ByteArray(0), "empty.csv")
        assertTrue(book.isEmpty)
        assertTrue(book.notes.isEmpty())
    }

    @Test
    fun `a huge file stops at the cell limit and says so`() {
        val text = (1..20).joinToString("\n") { "a,b,c" }
        val parsed = CsvReader.parse(text, ',', maxCells = 10)
        assertTrue(parsed.truncated)
        assertEquals(4, parsed.rows.size)
    }

    @Test
    fun `a blank line in the middle is kept as an empty row`() {
        val r = rows("a\n\nb\n")
        assertEquals(listOf(listOf("a"), listOf(""), listOf("b")), r)
        assertNull(r.getOrNull(3))
    }
}
