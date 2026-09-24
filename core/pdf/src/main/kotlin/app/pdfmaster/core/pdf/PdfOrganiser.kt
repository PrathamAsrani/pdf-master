package app.pdfmaster.core.pdf

/**
 * One page of one source document, named by where it came from.
 *
 * [source] indexes the list of files handed to [PdfOrganiser]; [pageIndex] is
 * zero-based within that file. A merge is just a list of these in the order
 * they should appear, which is why reordering pages, reordering whole
 * documents and dropping pages are all the same operation to this class and
 * need no separate code.
 */
data class SourcePage(val source: Int, val pageIndex: Int)

/** What a split produced: a file's worth of bytes and the pages that went in. */
class SplitPart(val bytes: ByteArray, val pageNumbers: List<Int>)

/**
 * Merging and splitting.
 *
 * Both are the same act — choose pages, write a file — so both go through
 * [PdfPageAssembler] and neither redraws anything. The limits here are real
 * limits, not guesses: a merge of a thousand documents is allowed, and a
 * request for a page that does not exist is refused rather than quietly
 * skipped, because a silently shorter document is worse than an error.
 */
class PdfOrganiser {

    /**
     * Combines [pages] into one document, in exactly the order given.
     *
     * Each entry of [sources] is a whole PDF's bytes, already decrypted. A page
     * may be used more than once and any page may be left out; the order of
     * [pages] is the order of the result, so there is nothing else to say about
     * reordering.
     */
    fun merge(sources: List<ByteArray>, pages: List<SourcePage>): ByteArray {
        require(sources.isNotEmpty()) { "Nothing to merge." }
        require(sources.size <= MAX_DOCUMENTS) {
            "At most $MAX_DOCUMENTS documents can be merged at once."
        }
        require(pages.isNotEmpty()) { "A merged PDF needs at least one page." }

        val graphs = sources.map { PdfObjectGraph.parse(it) }
        val pageLists = graphs.map { it.pages() }
        val memos = graphs.map { HashMap<Int, Int>() }

        val assembler = PdfPageAssembler()
        for (page in pages) {
            val list = pageLists.getOrNull(page.source)
                ?: error("No document ${page.source} was given.")
            val source = list.getOrNull(page.pageIndex)
                ?: error("Document ${page.source} has no page ${page.pageIndex + 1}.")
            assembler.add(graphs[page.source], source, memos[page.source])
        }
        return assembler.finish()
    }

    /**
     * Pulls [pageIndices] out of one document into a new one, keeping the order
     * given.
     */
    fun extract(source: ByteArray, pageIndices: List<Int>): ByteArray =
        merge(listOf(source), pageIndices.map { SourcePage(source = 0, pageIndex = it) })

    /**
     * Splits [source] into one document per group in [groups].
     *
     * The caller decides the grouping — a run of ranges, one page each, or a
     * hand-picked set — so the three things the UI offers are three ways of
     * building this list rather than three code paths through the writer.
     * Groups may overlap and need not cover the document.
     */
    fun split(source: ByteArray, groups: List<List<Int>>): List<SplitPart> {
        require(groups.isNotEmpty()) { "Nothing to split into." }
        val wanted = groups.filter { it.isNotEmpty() }
        require(wanted.isNotEmpty()) { "Every part was empty." }

        return wanted.map { indices ->
            SplitPart(
                bytes = extract(source, indices),
                pageNumbers = indices.map { it + 1 },
            )
        }
    }

    /** How many pages a document has, without opening a renderer. */
    fun pageCount(source: ByteArray): Int =
        runCatching { PdfObjectGraph.parse(source).pages().size }.getOrDefault(0)

    companion object {
        /** The ceiling on one merge. */
        const val MAX_DOCUMENTS = 1000
    }
}

/**
 * The ways a document can be cut up.
 *
 * Kept here rather than in the UI because each one is a rule about page
 * numbers, and a rule about page numbers is worth testing without a screen.
 * Every function takes and returns **zero-based** indices; the UI talks in page
 * numbers and converts at its edge, which is the only place the two meet.
 */
object SplitPlans {

    /**
     * Consecutive ranges, each becoming one document: 1–50 and 51–100 gives two.
     *
     * Bounds are inclusive and clamped to the document, and a range whose start
     * is past its end is dropped rather than producing an empty file.
     */
    fun ranges(pageCount: Int, ranges: List<IntRange>): List<List<Int>> =
        ranges.mapNotNull { range ->
            val from = range.first.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
            val to = range.last.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
            if (pageCount == 0 || from > to) null else (from..to).toList()
        }

    /**
     * The most files a document can be cut into: one per page.
     *
     * Asking for more than that, or for fewer than one, is refused rather than
     * quietly clamped — someone who typed 40 for a 12-page document has made a
     * mistake, and silently producing 12 files hides it.
     */
    fun fileCountFits(pageCount: Int, fileCount: Int): Boolean =
        fileCount in 1..pageCount

    /**
     * [fileCount] documents, with every page put where [fileOf] says.
     *
     * [fileOf] answers with a zero-based file number for a zero-based page.
     * A page assigned outside the range is dropped, and an empty group is left
     * out of the result — the caller checks [everyFileUsed] first if an empty
     * one should be an error rather than a smaller set of files.
     */
    fun intoFiles(pageCount: Int, fileCount: Int, fileOf: (Int) -> Int): List<List<Int>> {
        if (!fileCountFits(pageCount, fileCount)) return emptyList()
        val buckets = List(fileCount) { ArrayList<Int>() }
        for (page in 0 until pageCount) {
            val file = fileOf(page)
            if (file in 0 until fileCount) buckets[file].add(page)
        }
        return buckets.filter { it.isNotEmpty() }
    }

    /** True when every file would hold at least one page. */
    fun everyFileUsed(pageCount: Int, fileCount: Int, fileOf: (Int) -> Int): Boolean =
        fileCountFits(pageCount, fileCount) &&
            (0 until fileCount).all { file -> (0 until pageCount).any { fileOf(it) == file } }

    /**
     * A sensible starting point: the pages dealt into [fileCount] runs as
     * evenly as they go, in order, with the remainder spread over the first
     * files rather than dumped on the last.
     */
    fun evenGroups(pageCount: Int, fileCount: Int): List<Int> {
        if (!fileCountFits(pageCount, fileCount)) return List(pageCount) { 0 }
        val base = pageCount / fileCount
        val extra = pageCount % fileCount
        val assignment = ArrayList<Int>(pageCount)
        var file = 0
        var left = base + if (extra > 0) 1 else 0
        for (page in 0 until pageCount) {
            assignment.add(file)
            left--
            if (left == 0 && file < fileCount - 1) {
                file++
                left = base + if (file < extra) 1 else 0
            }
        }
        return assignment
    }

    /** One document per page: a hundred pages become a hundred files. */
    fun everyPage(pageCount: Int): List<List<Int>> = (0 until pageCount).map { listOf(it) }

    /**
     * One document holding exactly the pages picked, in page order.
     *
     * Duplicates are dropped and anything outside the document is ignored, so a
     * selection built by tapping thumbnails cannot produce a broken file.
     */
    fun chosen(pageCount: Int, pages: Collection<Int>): List<List<Int>> {
        val kept = pages.filter { it in 0 until pageCount }.distinct().sorted()
        return if (kept.isEmpty()) emptyList() else listOf(kept)
    }
}
