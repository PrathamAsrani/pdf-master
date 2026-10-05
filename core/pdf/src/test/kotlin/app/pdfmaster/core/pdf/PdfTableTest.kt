package app.pdfmaster.core.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Finding tables on a page.
 *
 * Both algorithms are exercised against hand-built pages, because the thing
 * being tested is a *judgement* — is this a table? — and the only way to pin a
 * judgement is to state the cases. The one that matters most is the negative:
 * a page of prose must produce no table at all, or every document converts into
 * a spreadsheet of nonsense.
 */
class PdfTableTest {

    private val extractor = PdfTableExtractor()

    @Test
    fun `a ruled table is read from its own lines`() {
        val table = extractor.extract(ruledTable()).singleOrNull()

        assertEquals(PdfTableExtractor.Method.LATTICE, table?.method)
        assertEquals(listOf("Region", "Q1"), table?.rows?.get(0))
        assertEquals(listOf("North", "1200"), table?.rows?.get(1))
        assertEquals(listOf("South", "980"), table?.rows?.get(2))
    }

    @Test
    fun `an unruled table is inferred from the gaps between its columns`() {
        val table = extractor.extract(spacedTable()).singleOrNull()

        assertEquals(PdfTableExtractor.Method.STREAM, table?.method)
        assertEquals(2, table?.columnCount)
        assertEquals(listOf("Region", "Q1"), table?.rows?.get(0))
        assertEquals(listOf("West", "870"), table?.rows?.last())
    }

    @Test
    fun `a page of prose is not a table`() {
        // The check that keeps every document from converting into a
        // spreadsheet: running text has no channel down it.
        assertTrue(extractor.extract(prose()).isEmpty())
    }

    @Test
    fun `a page with nothing on it produces nothing`() {
        assertTrue(extractor.extract(empty()).isEmpty())
    }

    @Test
    fun `a file that is not a PDF produces nothing rather than throwing`() {
        assertTrue(extractor.extract(byteArrayOf(1, 2, 3)).isEmpty())
    }

    @Test
    fun `the page a table came from is reported`() {
        val table = extractor.extract(ruledTable()).single()
        assertEquals(0, table.pageIndex)
    }

    // ---- pages -------------------------------------------------------------

    /** Three rows, two columns, with every rule drawn as a thin filled bar. */
    private fun ruledTable(): ByteArray {
        val content = buildString {
            // Verticals at x = 40, 200, 360; horizontals at y = 700, 670, 640, 610.
            for (x in listOf(40, 200, 360)) append("$x 610 1 90 re f\n")
            for (y in listOf(610, 640, 670, 700)) append("40 $y 320 1 re f\n")
            append("BT /F1 10 Tf 1 0 0 1 50 678 Tm (Region) Tj ET\n")
            append("BT /F1 10 Tf 1 0 0 1 210 678 Tm (Q1) Tj ET\n")
            append("BT /F1 10 Tf 1 0 0 1 50 648 Tm (North) Tj ET\n")
            append("BT /F1 10 Tf 1 0 0 1 210 648 Tm (1200) Tj ET\n")
            append("BT /F1 10 Tf 1 0 0 1 50 618 Tm (South) Tj ET\n")
            append("BT /F1 10 Tf 1 0 0 1 210 618 Tm (980) Tj ET\n")
        }
        return page(content)
    }

    /** The same shape with no rules at all, and a wide gap between columns. */
    private fun spacedTable(): ByteArray {
        val content = buildString {
            val rows = listOf(
                "Region" to "Q1",
                "North" to "1200",
                "South" to "980",
                "West" to "870",
            )
            rows.forEachIndexed { index, (left, right) ->
                val y = 700 - index * 30
                append("BT /F1 10 Tf 1 0 0 1 50 $y Tm ($left) Tj ET\n")
                append("BT /F1 10 Tf 1 0 0 1 260 $y Tm ($right) Tj ET\n")
            }
        }
        return page(content)
    }

    /** Full-width lines of running text: no channel, no table. */
    private fun prose(): ByteArray {
        val content = buildString {
            val lines = listOf(
                "The quarterly results show a broad improvement across every region",
                "and the north in particular grew faster than had been forecast at",
                "the start of the year despite the well documented supply problems",
                "which affected the first two months of trading in that territory.",
            )
            lines.forEachIndexed { index, line ->
                append("BT /F1 10 Tf 1 0 0 1 40 ${700 - index * 20} Tm ($line) Tj ET\n")
            }
        }
        return page(content)
    }

    private fun empty(): ByteArray = page("")

    private fun page(operations: String): ByteArray {
        val content = operations.toByteArray(Charsets.ISO_8859_1)
        return buildString {
            append("%PDF-1.4\n")
            append("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
            append("2 0 obj\n<< /Type /Pages /Count 1 /Kids [3 0 R] >>\nendobj\n")
            append(
                "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 792] " +
                    "/Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>\nendobj\n",
            )
            append(
                "4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica " +
                    "/Encoding /WinAnsiEncoding >>\nendobj\n",
            )
            append("5 0 obj\n<< /Length ${content.size} >>\nstream\n")
            append(operations)
            append("\nendstream\nendobj\n")
            append("trailer\n<< /Size 6 /Root 1 0 R >>\n%%EOF\n")
        }.toByteArray(Charsets.ISO_8859_1)
    }
}
