package app.pdfmaster.core.office

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Excel number formats, one rule per test. Expected strings are what Excel
 * shows for the same value and code (and what SheetJS SSF produces).
 */
class NumberFormatTest {

    private fun f(value: Double, code: String?) = NumberFormat.format(value, code).text
    private fun color(value: Double, code: String) = NumberFormat.format(value, code).color

    // ---- General ----

    @Test
    fun `general shows integers in full and fractions in eleven characters`() {
        assertEquals("0", f(0.0, "General"))
        assertEquals("42", f(42.0, null))
        assertEquals("-42", f(-42.0, ""))
        assertEquals("12345678901", f(12345678901.0, "General"))
        assertEquals("0.333333333", f(1.0 / 3, "General"))
        assertEquals("123456.789", f(123456.789012, "General"))
        assertEquals("0.000123457", f(0.000123456789, "General"))
        assertEquals("1.5", f(1.5, "general"))
    }

    @Test
    fun `general switches to scientific for very large and very small numbers`() {
        assertEquals("1E+11", f(1e11, "General"))
        assertEquals("1.23457E+15", f(1234567890123456.0, "General"))
        assertEquals("1.23457E-10", f(1.23456789e-10, "General"))
        assertEquals("-2.5E+20", f(-2.5e20, "General"))
    }

    @Test
    fun `not a number reads as an error`() {
        assertEquals("#NUM!", f(Double.NaN, "0"))
        assertEquals("#NUM!", f(Double.POSITIVE_INFINITY, "0"))
    }

    // ---- Placeholders ----

    @Test
    fun `zero pads, hash does not, question mark pads with a space`() {
        assertEquals("007", f(7.0, "000"))
        assertEquals("7", f(7.0, "###"))
        assertEquals("  7", f(7.0, "???"))
        assertEquals("12345", f(12345.0, "00"))
        assertEquals("", f(0.0, "#"))
        assertEquals("0", f(0.0, "0"))
    }

    @Test
    fun `decimals round half away from zero and trim by placeholder`() {
        assertEquals("3.14", f(3.14159, "0.00"))
        assertEquals("2.50", f(2.5, "0.00"))
        // Stored as 1.00499999…; Excel works to 15 digits and still shows 1.01.
        assertEquals("1.01", f(1.005, "0.00"))
        assertEquals("3", f(2.5, "0"))
        assertEquals("-3", f(-2.5, "0"))
        assertEquals("2.5", f(2.5, "0.##"))
        assertEquals("2.", f(2.0, "0.##"))
        assertEquals("2.5 ", f(2.5, "0.0?"))
        assertEquals(".50", f(0.5, "#.00"))
        assertEquals("0.50", f(0.5, "0.00"))
    }

    @Test
    fun `thousands separators group the integer part`() {
        assertEquals("1,234,567", f(1234567.0, "#,##0"))
        assertEquals("1,234.50", f(1234.5, "#,##0.00"))
        assertEquals("0", f(0.0, "#,##0"))
        assertEquals("999", f(999.0, "#,##0"))
        assertEquals("-1,000", f(-1000.0, "#,##0"))
    }

    @Test
    fun `trailing commas scale by thousands`() {
        assertEquals("1,235", f(1234567.0, "#,##0,"))
        assertEquals("1.2", f(1234567.0, "0.0,,"))
        assertEquals("12K", f(12345.0, "0,\"K\""))
    }

    @Test
    fun `percent multiplies by a hundred`() {
        assertEquals("13%", f(0.125, "0%"))
        assertEquals("12.50%", f(0.125, "0.00%"))
        assertEquals("-5%", f(-0.05, "0%"))
    }

    @Test
    fun `literals sit between digits as written`() {
        assertEquals("(555) 123-4567", f(5551234567.0, "(###) ###-####"))
        assertEquals("123-45-6789", f(123456789.0, "000-00-0000"))
        assertEquals("12 kg", f(12.0, "0 \"kg\""))
        assertEquals("12 kg", f(12.0, "0\\ \\k\\g"))
        assertEquals("Total: 9", f(9.0, "\"Total: \"0"))
    }

    @Test
    fun `underscore pads with a space and star fill is dropped`() {
        assertEquals("5 ", f(5.0, "0_)"))
        assertEquals("$5", f(5.0, "$* 0").replace(" ", ""))
        assertEquals("$5", f(5.0, "\"$\"*-0").replace(" ", ""))
    }

    @Test
    fun `currency in brackets is shown as its symbol`() {
        assertEquals("₹1,234.50", f(1234.5, "[\$₹-4009]#,##0.00"))
        assertEquals("€12", f(12.0, "[\$€-407]0"))
        assertEquals("12 USD", f(12.0, "0 [\$USD]"))
    }

    // ---- Sections ----

    @Test
    fun `one section adds the minus itself`() {
        assertEquals("-12.00", f(-12.0, "0.00"))
        assertEquals("-0", f(-0.4, "0"))
    }

    @Test
    fun `two sections split positive and negative, and the negative writes its own sign`() {
        val code = "#,##0.00;(#,##0.00)"
        assertEquals("1,234.00", f(1234.0, code))
        assertEquals("(1,234.00)", f(-1234.0, code))
        assertEquals("0.00", f(0.0, code))
    }

    @Test
    fun `a third section is for zero, and can be text alone`() {
        val code = "0;-0;\"zero\""
        assertEquals("5", f(5.0, code))
        assertEquals("-5", f(-5.0, code))
        assertEquals("zero", f(0.0, code))
        assertEquals("-", f(0.0, "0;0;\"-\""))
    }

    @Test
    fun `the fourth section formats text, and @ alone formats text`() {
        assertEquals("Name: Asha", NumberFormat.formatText("Asha", "0;0;0;\"Name: \"@").text)
        assertEquals("Asha", NumberFormat.formatText("Asha", "@").text)
        assertEquals("[Asha]", NumberFormat.formatText("Asha", "\"[\"@\"]\"").text)
        assertEquals("Asha", NumberFormat.formatText("Asha", "0.00").text)
        assertEquals("Asha", NumberFormat.formatText("Asha", null).text)
    }

    @Test
    fun `a text section does not swallow numbers`() {
        assertEquals("-7", f(-7.0, "0;@"))
        assertEquals("7", f(7.0, "0;@"))
    }

    @Test
    fun `colours are reported by name and by palette number`() {
        assertEquals(0xFF0000, color(-1.0, "0;[Red]0"))
        assertNull(color(1.0, "0;[Red]0"))
        assertEquals(0x0000FF, color(1.0, "[Blue]0"))
        assertEquals("1", f(1.0, "[Blue]0"))
        assertEquals(0x000000, color(1.0, "[Color1]0"))
        assertEquals(0xFF0000, color(1.0, "[Color3]0"))
    }

    @Test
    fun `conditions pick the first matching section and keep the sign`() {
        val code = "[Red][<=-25]0;[Blue][>=25]0;[Green]0"
        assertEquals(0xFF0000, color(-30.0, code))
        assertEquals("-30", f(-30.0, code))
        assertEquals(0x0000FF, color(30.0, code))
        assertEquals(0x00FF00, color(5.0, code))
        assertEquals("-5", f(-5.0, code))
        assertEquals("1.5K", f(1500.0, "[>=1000]0.0,\"K\";0"))
        assertEquals("999", f(999.0, "[>=1000]0.0,\"K\";0"))
    }

    @Test
    fun `semicolons inside quotes and brackets do not split sections`() {
        assertEquals("a;b 1", f(1.0, "\"a;b \"0"))
        assertEquals("x", f(0.0, "0;0;\"x\""))
    }

    // ---- Scientific and fractions ----

    @Test
    fun `scientific notation`() {
        assertEquals("1.23E+03", f(1234.0, "0.00E+00"))
        assertEquals("1.23E-03", f(0.00123, "0.00E+00"))
        assertEquals("1.23E3", f(1234.0, "0.00E-0"))
        assertEquals("1.00E+01", f(9.999, "0.00E+00"))
        assertEquals("0.00E+00", f(0.0, "0.00E+00"))
        assertEquals("-1.5E+02", f(-150.0, "0.0E+00"))
    }

    @Test
    fun `engineering notation keeps the exponent a multiple of three`() {
        assertEquals("12.3E+3", f(12345.0, "##0.0E+0"))
        assertEquals("123.5E+3", f(123456.0, "##0.0E+0"))
        assertEquals("1.2E+6", f(1234567.0, "##0.0E+0"))
    }

    @Test
    fun `fractions find the closest one the denominator allows`() {
        assertEquals("1 1/2", f(1.5, "# ?/?"))
        assertEquals("3 1/3", f(3.3333, "# ?/?"))
        assertEquals(" 1/4", f(0.25, "# ?/?"))
        assertEquals("1 25/76", f(1.329, "# ??/??").trimEnd())
        assertEquals("3/2", f(1.5, "?/?"))
        assertEquals("0", f(0.0, "# ?/?"))
        assertEquals("2    ", f(2.0, "# ?/?"))
    }

    @Test
    fun `a fixed denominator rounds to it`() {
        assertEquals("1 3/8", f(1.4, "# ?/8"))
        assertEquals("5/16", f(0.3125, "# ??/16").trim())
    }

    @Test
    fun `negative fractions carry the minus`() {
        assertEquals("-1 1/2", f(-1.5, "# ?/?"))
    }

    // ---- Dates and times ----

    @Test
    fun `serials become dates`() {
        assertEquals("14/07/2026", f(46217.0, "dd/mm/yyyy"))
        assertEquals("14-Jul-26", f(46217.0, "d-mmm-yy"))
        assertEquals("July 14, 2026", f(46217.0, "mmmm d, yyyy"))
        assertEquals("Tue, 14 Jul", f(46217.0, "ddd, d mmm"))
        assertEquals("Tuesday", f(46217.0, "dddd"))
        assertEquals("J", f(46217.0, "mmmmm"))
        assertEquals("7/14/26", f(46217.0, "m/d/yy"))
        assertEquals("2026-07-14", f(46217.0, "yyyy-mm-dd"))
    }

    @Test
    fun `Excel's 1900 leap year bug is reproduced`() {
        assertEquals("1900-01-01", f(1.0, "yyyy-mm-dd"))
        assertEquals("1900-02-28", f(59.0, "yyyy-mm-dd"))
        assertEquals("1900-02-29", f(60.0, "yyyy-mm-dd"))
        assertEquals("1900-03-01", f(61.0, "yyyy-mm-dd"))
        assertEquals("1900-01-00", f(0.0, "yyyy-mm-dd"))
    }

    @Test
    fun `the 1904 date system starts four years later and has no phantom day`() {
        assertEquals("1904-01-01", NumberFormat.format(0.0, "yyyy-mm-dd", date1904 = true).text)
        assertEquals("2030-07-15", NumberFormat.format(46217.0, "yyyy-mm-dd", date1904 = true).text)
    }

    @Test
    fun `m is minutes beside hours or seconds and a month otherwise`() {
        val noonAndHalf = 46217.0 + 12.5 / 24 + 1.0 / 1440 * 0 // 12:30
        assertEquals("12:30", f(noonAndHalf, "h:mm"))
        assertEquals("07/14", f(noonAndHalf, "mm/dd"))
        assertEquals("30:00", f(noonAndHalf, "mm:ss"))
        assertEquals("14/07/2026 12:30", f(noonAndHalf, "dd/mm/yyyy h:mm"))
        assertEquals("12:30:00", f(noonAndHalf, "hh:mm:ss"))
    }

    @Test
    fun `twelve hour clock with AM and PM`() {
        assertEquals("12:00 AM", f(46217.0, "h:mm AM/PM"))
        assertEquals("12:00 PM", f(46217.5, "h:mm AM/PM"))
        assertEquals("3:45 PM", f(46217.0 + 15.75 / 24, "h:mm AM/PM"))
        assertEquals("9:05 a", f(46217.0 + (9 + 5.0 / 60) / 24, "h:mm a/p").lowercase())
        assertEquals("3:45:00 PM", f(46217.0 + 15.75 / 24, "h:mm:ss AM/PM"))
    }

    @Test
    fun `seconds round to what is shown`() {
        val almostMinute = (59.6 / 86400)
        assertEquals("00:01:00", f(almostMinute, "hh:mm:ss"))
        assertEquals("00:00:59.6", f(almostMinute, "hh:mm:ss.0"))
        assertEquals("00:59.60", f(almostMinute, "mm:ss.00"))
    }

    @Test
    fun `elapsed time counts past a day`() {
        assertEquals("27:30:00", f(1.0 + 3.5 / 24, "[h]:mm:ss"))
        assertEquals("90:00", f(1.5 / 24, "[mm]:ss"))
        assertEquals("3600", f(1.0 / 24, "[ss]"))
    }

    @Test
    fun `a date format shows a coloured or quoted literal around the date`() {
        assertEquals("Due 14/07", f(46217.0, "\"Due \"dd/mm"))
        assertEquals(0xFF0000, color(46217.0, "[Red]dd/mm/yyyy"))
    }

    @Test
    fun `negative serials are not dates`() {
        assertEquals("-1", f(-1.0, "dd/mm/yyyy"))
    }

    @Test
    fun `date detection`() {
        assertTrue(NumberFormat.isDate("dd/mm/yyyy"))
        assertTrue(NumberFormat.isDate("h:mm AM/PM"))
        assertTrue(NumberFormat.isDate("[h]:mm"))
        assertFalse(NumberFormat.isDate("#,##0.00"))
        assertFalse(NumberFormat.isDate("\"day\" 0"))
        assertFalse(NumberFormat.isDate("[Red]0.00"))
    }

    // ---- Built-ins ----

    @Test
    fun `built-in formats by id`() {
        fun b(id: Int, v: Double) = f(v, NumberFormat.builtIn(id))
        assertEquals("General", NumberFormat.builtIn(0))
        assertEquals("1235", b(1, 1234.5))
        assertEquals("1234.50", b(2, 1234.5))
        assertEquals("1,235", b(3, 1234.5))
        assertEquals("1,234.50", b(4, 1234.5))
        assertEquals("(\$1,235)", b(5, -1234.5))
        assertEquals("50%", b(9, 0.5))
        assertEquals("1.23E+03", b(11, 1234.0))
        assertEquals("14/07/2026", b(14, 46217.0))
        assertEquals("14-Jul-26", b(15, 46217.0))
        assertEquals("Jul-26", b(17, 46217.0))
        assertEquals("12:00 PM", b(18, 0.5))
        assertEquals("13:30", b(20, 13.5 / 24))
        assertEquals("(1,234)", b(37, -1234.0))
        assertEquals(0xFF0000, NumberFormat.format(-1.0, NumberFormat.builtIn(38)).color)
        assertEquals("27:00:00", b(46, 1.125))
        assertEquals("@", NumberFormat.builtIn(49))
        assertNull(NumberFormat.builtIn(23))
    }

    @Test
    fun `accounting formats align and show a dash for zero`() {
        val code = NumberFormat.builtIn(43)
        assertEquals("1,234.50", f(1234.5, code).trim())
        assertEquals("(1,234.50)", f(-1234.5, code).trim())
        assertEquals("-", f(0.0, code).trim())
        assertEquals("Asha", NumberFormat.formatText("Asha", code).text.trim())
    }
}
