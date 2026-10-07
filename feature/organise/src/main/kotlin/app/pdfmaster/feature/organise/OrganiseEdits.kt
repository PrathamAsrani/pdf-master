package app.pdfmaster.feature.organise

import app.pdfmaster.core.data.MergePage
import app.pdfmaster.core.data.MergeSource
import app.pdfmaster.core.model.duplexInterleave
import app.pdfmaster.core.model.insertAt
import app.pdfmaster.core.model.moveItem
import app.pdfmaster.core.pdf.PageSizePt
import java.util.UUID

/**
 * Everything Organize does to the page list, as plain functions from one list
 * to the next.
 *
 * The same model as Merge: one flat list of pages, each pointing at where it
 * came from. Moving, deleting, turning, duplicating and inserting are list
 * operations on it, so none can lose a page it was not asked to remove, and
 * every one is tested here without a screen.
 */
internal object OrganiseEdits {

    /** Where new pages go: after the last selected page, or at the end. */
    fun insertionIndex(pages: List<MergePage>, selected: Set<String>): Int {
        val last = pages.indexOfLast { it.id in selected }
        return if (last < 0) pages.size else last + 1
    }

    fun move(pages: List<MergePage>, from: Int, to: Int): List<MergePage> = pages.moveItem(from, to)

    /** Turns every selected page by [quarterTurns] clockwise. */
    fun rotate(pages: List<MergePage>, selected: Set<String>, quarterTurns: Int): List<MergePage> =
        pages.map { if (it.id in selected) it.copy(quarterTurns = Math.floorMod(it.quarterTurns + quarterTurns, 4)) else it }

    /**
     * Removes the selected pages — unless that would remove every page, which
     * answers null: a PDF needs at least one, and refusing says so where
     * quietly keeping one would not.
     */
    fun delete(pages: List<MergePage>, selected: Set<String>): List<MergePage>? {
        val kept = pages.filterNot { it.id in selected }
        return if (kept.isEmpty()) null else kept
    }

    /** Each selected page gets a copy straight after it, turned the same way. */
    fun duplicate(pages: List<MergePage>, selected: Set<String>): List<MergePage> =
        pages.flatMap { if (it.id in selected) listOf(it, it.copy(id = UUID.randomUUID().toString())) else listOf(it) }

    /**
     * A blank page at [index], the size of the page just before it as it will
     * be seen — turns included — so a blank inserted into a landscape run is
     * landscape. With nothing before it, the size of the page after; with no
     * pages at all, A4.
     */
    fun insertBlank(pages: List<MergePage>, sources: List<MergeSource>, index: Int): List<MergePage> {
        val at = index.coerceIn(0, pages.size)
        val neighbour = pages.getOrNull(at - 1) ?: pages.getOrNull(at)
        val size = neighbour?.let { shownSize(it, sources) } ?: A4
        return pages.insertAt(at, listOf(MergePage.blank(size)))
    }

    /** Every page of a newly added source, at [index]. */
    fun insertSource(pages: List<MergePage>, sourceIndex: Int, source: MergeSource, index: Int): List<MergePage> =
        pages.insertAt(index, (0 until source.pageCount).map { MergePage(source = sourceIndex, pageIndex = it) })

    fun reverse(pages: List<MergePage>): List<MergePage> = pages.reversed()

    /** Fronts then backs-in-reverse, back into reading order. See [duplexInterleave]. */
    fun duplex(pages: List<MergePage>): List<MergePage> = pages.duplexInterleave()

    /**
     * Whether saving would change anything. The original order, untouched,
     * is the document that already exists, and saving a copy of it is a
     * button that does nothing useful.
     */
    fun changed(pages: List<MergePage>, original: List<MergePage>): Boolean =
        pages.map { it.id to Math.floorMod(it.quarterTurns, 4) } != original.map { it.id to 0 }

    /** A page's size as it will appear, after its own rotation and any turns. */
    fun shownSize(page: MergePage, sources: List<MergeSource>): PageSizePt? {
        val base = page.blank ?: sources.getOrNull(page.source)?.pageSizes?.getOrNull(page.pageIndex) ?: return null
        return if (Math.floorMod(page.quarterTurns, 2) == 1) PageSizePt(base.heightPt, base.widthPt) else base
    }

    val A4 = PageSizePt(595f, 842f)
}
