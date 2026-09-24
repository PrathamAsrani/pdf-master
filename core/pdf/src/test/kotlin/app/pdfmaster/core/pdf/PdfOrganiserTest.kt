package app.pdfmaster.core.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Merging and splitting, checked by reading the result back rather than by
 * trusting the writer.
 *
 * plain.pdf is two pages: "Quarterly report page one" and "Second page is
 * confidential". Every assertion about what survived a copy is made with the
 * text extractor, which is what a reader, a search or a copy-and-paste would
 * see — a merged page that renders but has lost its font or its content stream
 * would pass a byte-count check and fail here.
 */
class PdfOrganiserTest {

    private val organiser = PdfOrganiser()
    private val plain = requireNotNull(javaClass.getResourceAsStream("/protected/plain.pdf")).use { it.readBytes() }

    private fun pagesOf(pdf: ByteArray) = PdfTextExtractor().extract(pdf).pages
    private fun textOf(pdf: ByteArray, index: Int): String =
        pagesOf(pdf)[index].blocks.joinToString(" ") { it.toString() }

    @Test
    fun `merging two documents keeps every page, in the order given`() {
        val merged = organiser.merge(
            sources = listOf(plain, plain),
            pages = listOf(
                SourcePage(source = 1, pageIndex = 1),
                SourcePage(source = 0, pageIndex = 0),
                SourcePage(source = 0, pageIndex = 1),
            ),
        )

        assertEquals(3, PdfObjectGraph.parse(merged).pages().size)
        assertTrue(textOf(merged, 0).contains("Second page is confidential"))
        assertTrue(textOf(merged, 1).contains("Quarterly report page one"))
        assertTrue(textOf(merged, 2).contains("Second page is confidential"))
    }

    @Test
    fun `a merged page keeps its text rather than becoming a picture of it`() {
        val merged = organiser.merge(listOf(plain), listOf(SourcePage(0, 0)))
        assertTrue(
            "the words must still be readable in the file",
            textOf(merged, 0).contains("Quarterly report page one"),
        )
    }

    @Test
    fun `a page left out of the merge is gone from the file, not merely hidden`() {
        val merged = organiser.merge(listOf(plain), listOf(SourcePage(0, 0)))

        assertEquals(1, PdfObjectGraph.parse(merged).pages().size)
        assertFalse(
            "the dropped page's words must not survive anywhere",
            String(merged, Charsets.ISO_8859_1).contains("Second page is confidential"),
        )
    }

    @Test
    fun `a font used by many pages is embedded once, not once per page`() {
        // The same page twenty times. Without one memo per source file, each
        // copy would drag its own font and content stream in behind it, and a
        // merge of a real document would be enormous.
        val twenty = organiser.merge(listOf(plain), List(20) { SourcePage(0, 0) })
        val text = String(twenty, Charsets.ISO_8859_1)

        assertEquals(20, PdfObjectGraph.parse(twenty).pages().size)
        assertEquals("the font belongs to the file once", 1, text.windowedCount("/BaseFont"))

        // Twenty pages cost exactly nineteen more objects than one page: the
        // page dictionaries themselves, and nothing else duplicated.
        val one = PdfObjectGraph.parse(organiser.merge(listOf(plain), listOf(SourcePage(0, 0))))
        assertEquals(
            one.objectNumbers.size + 19,
            PdfObjectGraph.parse(twenty).objectNumbers.size,
        )
    }

    @Test
    fun `twenty copies of a page cost twenty page objects and nothing more`() {
        val one = organiser.merge(listOf(plain), listOf(SourcePage(0, 0)))
        val twenty = organiser.merge(listOf(plain), List(20) { SourcePage(0, 0) })

        // Each extra page is a small dictionary and an xref entry — hundreds of
        // bytes, not the kilobytes a duplicated resource set would cost.
        val perExtraPage = (twenty.size - one.size) / 19
        assertTrue("an extra page cost $perExtraPage bytes", perExtraPage < 400)
    }

    private fun String.windowedCount(needle: String): Int {
        var at = indexOf(needle)
        var found = 0
        while (at >= 0) {
            found++
            at = indexOf(needle, at + needle.length)
        }
        return found
    }

    /** The page box, resolved the way a reader resolves it. */
    private fun boxOf(pdf: ByteArray, index: Int): List<Float> {
        val graph = PdfObjectGraph.parse(pdf)
        val page = graph.pages()[index]
        var node: PdfDictionary? = page
        var guard = 0
        while (node != null && guard++ < 32) {
            graph.array(node["MediaBox"])?.mapNotNull { graph.number(it)?.toFloat() }
                ?.takeIf { it.size == 4 }?.let { return it }
            node = graph.dictionary(node["Parent"])
        }
        return emptyList()
    }

    @Test
    fun `a merged page keeps the size it had, including one it inherited`() {
        val original = boxOf(plain, 0)
        val merged = organiser.merge(listOf(plain), listOf(SourcePage(0, 0)))

        assertEquals("the source must have a resolvable box for this to mean anything", 4, original.size)
        assertEquals(original, boxOf(merged, 0))
    }

    @Test
    fun `a page whose size lives on its parent still carries it after extraction`() {
        // A file that keeps MediaBox on the Pages node and not on the page —
        // legal, common, and the case a naive copy silently turns into Letter.
        val inheriting = inheritedSizePdf()
        val extracted = organiser.extract(inheriting, listOf(0))

        assertEquals(listOf(0f, 0f, 200f, 400f), boxOf(extracted, 0))
    }

    /** Two pages, 200x400, with the box declared once on the tree node. */
    private fun inheritedSizePdf(): ByteArray {
        val content = "BT /F1 12 Tf 20 200 Td (Inherited) Tj ET".toByteArray(Charsets.ISO_8859_1)
        val body = StringBuilder()
        body.append("%PDF-1.4\n")
        body.append("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        body.append(
            "2 0 obj\n<< /Type /Pages /Count 1 /Kids [3 0 R] /MediaBox [0 0 200 400] " +
                "/Resources << /Font << /F1 4 0 R >> >> >>\nendobj\n",
        )
        body.append("3 0 obj\n<< /Type /Page /Parent 2 0 R /Contents 5 0 R >>\nendobj\n")
        body.append(
            "4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica " +
                "/Encoding /WinAnsiEncoding >>\nendobj\n",
        )
        body.append("5 0 obj\n<< /Length ${content.size} >>\nstream\n")
        body.append(String(content, Charsets.ISO_8859_1))
        body.append("\nendstream\nendobj\n")
        body.append("trailer\n<< /Size 6 /Root 1 0 R >>\n%%EOF\n")
        return body.toString().toByteArray(Charsets.ISO_8859_1)
    }

    @Test
    fun `splitting by range produces one document per range`() {
        val parts = organiser.split(plain, SplitPlans.ranges(pageCount = 2, ranges = listOf(0..0, 1..1)))

        assertEquals(2, parts.size)
        assertEquals(listOf(1), parts[0].pageNumbers)
        assertEquals(listOf(2), parts[1].pageNumbers)
        assertTrue(textOf(parts[0].bytes, 0).contains("Quarterly report page one"))
        assertTrue(textOf(parts[1].bytes, 0).contains("Second page is confidential"))
    }

    @Test
    fun `splitting every page produces one document per page`() {
        val parts = organiser.split(plain, SplitPlans.everyPage(pageCount = 2))

        assertEquals(2, parts.size)
        parts.forEach { assertEquals(1, PdfObjectGraph.parse(it.bytes).pages().size) }
    }

    @Test
    fun `splitting by chosen pages produces one document holding just those`() {
        val parts = organiser.split(plain, SplitPlans.chosen(pageCount = 2, pages = listOf(1)))

        assertEquals(1, parts.size)
        assertEquals(listOf(2), parts[0].pageNumbers)
        assertTrue(textOf(parts[0].bytes, 0).contains("Second page is confidential"))
        assertFalse(textOf(parts[0].bytes, 0).contains("Quarterly report"))
    }

    @Test
    fun `a range running past the end is trimmed to the document`() {
        val plan = SplitPlans.ranges(pageCount = 2, ranges = listOf(0..99))
        assertEquals(listOf(listOf(0, 1)), plan)
    }

    @Test
    fun `a backwards range is dropped rather than making an empty file`() {
        assertEquals(emptyList<List<Int>>(), SplitPlans.ranges(pageCount = 10, ranges = listOf(7..3)))
    }

    @Test
    fun `chosen pages are de-duplicated, sorted, and bounded by the document`() {
        val plan = SplitPlans.chosen(pageCount = 5, pages = listOf(4, 0, 4, 99, -1, 2))
        assertEquals(listOf(listOf(0, 2, 4)), plan)
    }

    @Test
    fun `choosing nothing produces no parts at all`() {
        assertEquals(emptyList<List<Int>>(), SplitPlans.chosen(pageCount = 5, pages = emptyList()))
    }

    @Test
    fun `merging refuses a page the document does not have`() {
        val failure = runCatching { organiser.merge(listOf(plain), listOf(SourcePage(0, 7))) }
        assertTrue("a missing page must be refused, not skipped", failure.isFailure)
    }

    @Test
    fun `merging refuses more documents than the limit allows`() {
        val tooMany = List(PdfOrganiser.MAX_DOCUMENTS + 1) { plain }
        val failure = runCatching { organiser.merge(tooMany, listOf(SourcePage(0, 0))) }
        assertTrue(failure.isFailure)
    }

    @Test
    fun `a thousand documents is within the limit`() {
        assertEquals(1000, PdfOrganiser.MAX_DOCUMENTS)
    }

    // ---- splitting into a chosen number of files ----------------------------

    @Test
    fun `asking for more files than there are pages is refused`() {
        assertFalse(SplitPlans.fileCountFits(pageCount = 12, fileCount = 40))
        assertEquals(emptyList<List<Int>>(), SplitPlans.intoFiles(12, 40) { 0 })
    }

    @Test
    fun `asking for fewer than one file is refused`() {
        assertFalse(SplitPlans.fileCountFits(pageCount = 12, fileCount = 0))
        assertFalse(SplitPlans.fileCountFits(pageCount = 12, fileCount = -3))
    }

    @Test
    fun `one file per page is the most that can be asked for`() {
        assertTrue(SplitPlans.fileCountFits(pageCount = 12, fileCount = 12))
        assertFalse(SplitPlans.fileCountFits(pageCount = 12, fileCount = 13))
    }

    @Test
    fun `pages go to the file they were assigned, in page order`() {
        // Deliberately out of order: page 0 to file 1, page 1 to file 0.
        val assignment = listOf(1, 0, 1, 0)
        val files = SplitPlans.intoFiles(pageCount = 4, fileCount = 2) { assignment[it] }

        assertEquals(listOf(listOf(1, 3), listOf(0, 2)), files)
    }

    @Test
    fun `an even split deals the remainder across the first files, not the last`() {
        // 10 pages into 3: 4, 3, 3 — never 3, 3, 4.
        assertEquals(
            listOf(0, 0, 0, 0, 1, 1, 1, 2, 2, 2),
            SplitPlans.evenGroups(pageCount = 10, fileCount = 3),
        )
        assertEquals(listOf(0, 0, 1, 1, 2, 2), SplitPlans.evenGroups(pageCount = 6, fileCount = 3))
        assertEquals(listOf(0, 1, 2), SplitPlans.evenGroups(pageCount = 3, fileCount = 3))
    }

    @Test
    fun `an even split covers every page exactly once`() {
        for (pages in 1..30) {
            for (files in 1..pages) {
                val assignment = SplitPlans.evenGroups(pages, files)
                assertEquals("$pages pages into $files", pages, assignment.size)
                assertTrue(
                    "$pages into $files left a file empty",
                    SplitPlans.everyFileUsed(pages, files) { assignment[it] },
                )
                val grouped = SplitPlans.intoFiles(pages, files) { assignment[it] }
                assertEquals("$pages into $files lost a file", files, grouped.size)
                assertEquals("$pages into $files lost a page", pages, grouped.sumOf { it.size })
            }
        }
    }

    @Test
    fun `a file nobody assigned a page to is reported rather than written empty`() {
        val assignment = listOf(0, 0, 0)
        assertFalse(SplitPlans.everyFileUsed(pageCount = 3, fileCount = 2) { assignment[it] })
        // And it is left out rather than produced as an empty document.
        assertEquals(listOf(listOf(0, 1, 2)), SplitPlans.intoFiles(3, 2) { assignment[it] })
    }

    @Test
    fun `splitting a real document into three assigned files keeps every page`() {
        val assignment = SplitPlans.evenGroups(pageCount = 2, fileCount = 2)
        val parts = organiser.split(plain, SplitPlans.intoFiles(2, 2) { assignment[it] })

        assertEquals(2, parts.size)
        assertTrue(textOf(parts[0].bytes, 0).contains("Quarterly report page one"))
        assertTrue(textOf(parts[1].bytes, 0).contains("Second page is confidential"))
    }
}
