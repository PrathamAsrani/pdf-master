package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.EditRect

/**
 * A piece of text as it sits on the page: what it says, where it is, how big
 * it is and what colour it was drawn in.
 *
 * [rect] is in the same space every edit uses — points from the top-left of the
 * page as displayed — so a run can be handed straight back as the target of an
 * erase or the position of a replacement.
 */
class PageTextRun(
    val text: String,
    val rect: EditRect,
    val sizePt: Float,
    /** 0xAARRGGBB, opaque; the colour the glyphs were filled with. */
    val colorArgb: Int,
    val bold: Boolean,
    val italic: Boolean,
)

/**
 * How wide a replacement for [run] may be before it runs into whatever is next
 * on its line.
 *
 * Not "everything out to the right margin": on a page laid out in columns — a
 * table of dates, a form, a two-column report — a box that wide reaches across
 * the cells beside it, so selecting one value appears to select half the row
 * and longer text wraps over a neighbour. The limit is the nearest run that
 * starts to the right on the same line, less [gapPt]; where there is nothing,
 * it is the page margin. Never narrower than the run being replaced.
 */
fun roomToTheRight(
    run: PageTextRun,
    others: List<PageTextRun>,
    pageWidthPt: Float,
    marginPt: Float,
    gapPt: Float,
): Float {
    val next = others
        .filter { it !== run && it.rect.left >= run.rect.right && sharesLine(it, run) }
        .minOfOrNull { it.rect.left }
    val edge = next?.minus(gapPt) ?: (pageWidthPt - marginPt)
    return (edge - run.rect.left).coerceAtLeast(run.rect.width)
}

/** Two runs are on the same line when their boxes overlap vertically at all. */
private fun sharesLine(one: PageTextRun, other: PageTextRun): Boolean =
    one.rect.top < other.rect.bottom && other.rect.top < one.rect.bottom

/**
 * Finds the text on a page so it can be edited.
 *
 * A PDF has no paragraphs and no editable fields: it has glyphs at
 * coordinates. What this returns is the nearest honest thing — each run of
 * characters that was drawn in one go, with the geometry needed to take it off
 * the page and put something else in its place.
 *
 * Replacing a run therefore means erasing those glyphs and drawing new ones,
 * which is what [app.pdfmaster.core.pdf.PdfContentEraser] and [PdfEditor] do
 * between them. The replacement is set in a font from this device, so spacing
 * shifts a little; that is the price of editing a format that was designed to
 * be final.
 */
class PdfPageText {

    fun runs(pdf: ByteArray, pageIndex: Int): List<PageTextRun> = runCatching {
        val graph = PdfObjectGraph.parse(pdf)
        val page = graph.pages().getOrNull(pageIndex) ?: return emptyList()
        val geometry = PageDisplaySpace.of(graph, page)

        // The lines come from the text extractor, so what can be tapped here is
        // exactly what a reader sees there: the same rules for what belongs on
        // a line, which glyph follows which, and where a space was meant.
        PdfTextExtractor().lines(graph, page)
            .flatMap { it.columns() }
            .filterNot { it.isBlank }
            .map { line ->
                val height = line.size.coerceAtLeast(MIN_SIZE_PT)
                PageTextRun(
                    text = line.text,
                    rect = geometry.display(line.left, line.y, line.right - line.left, height),
                    sizePt = height,
                    colorArgb = 0xFF000000.toInt() or line.color,
                    bold = line.bold,
                    italic = line.italic,
                )
            }
    }.getOrDefault(emptyList())

    private companion object {
        const val MIN_SIZE_PT = 4f

    }
}

/**
 * The page's box and rotation, and the one place that turns a position in the
 * page's own space into the top-left space the editor and the writer share.
 */
internal class PageDisplaySpace(
    private val x0: Float,
    private val y0: Float,
    private val x1: Float,
    private val y1: Float,
    private val rotate: Int,
) {
    /** A run drawn at [x], baseline [y], as a display rectangle. */
    fun display(x: Float, y: Float, width: Float, height: Float): EditRect {
        // The glyphs stand on the baseline, so the box starts a line-height above it.
        val left = x
        val bottom = y
        val top = y + height
        val corners = listOf(
            toDisplay(left, top),
            toDisplay(left + width, top),
            toDisplay(left + width, bottom),
            toDisplay(left, bottom),
        )
        val minX = corners.minOf { it.first }
        val minY = corners.minOf { it.second }
        return EditRect(
            left = minX,
            top = minY,
            width = corners.maxOf { it.first } - minX,
            height = corners.maxOf { it.second } - minY,
        )
    }

    private fun toDisplay(x: Float, y: Float): Pair<Float, Float> = when (rotate) {
        90 -> (y - y0) to (x - x0)
        180 -> (x1 - x) to (y - y0)
        270 -> (y1 - y) to (x1 - x)
        else -> (x - x0) to (y1 - y)
    }

    companion object {
        fun of(graph: PdfObjectGraph, page: PdfDictionary): PageDisplaySpace {
            val box = graph.array(page["MediaBox"])?.mapNotNull { graph.number(it)?.toFloat() }
                ?.takeIf { it.size == 4 } ?: listOf(0f, 0f, 612f, 792f)
            return PageDisplaySpace(
                x0 = minOf(box[0], box[2]),
                y0 = minOf(box[1], box[3]),
                x1 = maxOf(box[0], box[2]),
                y1 = maxOf(box[1], box[3]),
                rotate = ((graph.number(page["Rotate"])?.toInt() ?: 0) % 360 + 360) % 360,
            )
        }
    }
}
