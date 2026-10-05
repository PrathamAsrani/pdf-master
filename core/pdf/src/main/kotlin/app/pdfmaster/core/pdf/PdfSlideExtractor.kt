package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.Slide
import app.pdfmaster.core.model.SlideDeck
import app.pdfmaster.core.model.SlideRect
import app.pdfmaster.core.model.SlideShape
import app.pdfmaster.core.model.TextRun

/**
 * Turns the pages of a PDF into slides.
 *
 * A PDF has no slides. It has pages of glyphs at coordinates, and a great many
 * of them — including every one this app exports from a scan — have no text
 * layer at all. So this follows the rule the PDF-to-Word converter already
 * follows, for the same reason: **text where the page has text, and the page
 * image where it does not.** Inventing words for a page that has none is worse
 * than saying so.
 *
 * Pages that came back empty are named in [Extraction.pagesWithoutText] so the
 * caller can render those and only those, and the UI can say how many slides
 * are pictures rather than editable text.
 *
 * Positions are carried across as they were. A slide made from a page is the
 * page: the title sits where the heading sat, not where a template would have
 * put it.
 */
class PdfSlideExtractor {

    class Extraction(
        val deck: SlideDeck,
        /** Zero-based pages that had no text layer, in order. */
        val pagesWithoutText: List<Int>,
        /** True when the pages were not all the same size, so the deck used the first. */
        val mixedPageSizes: Boolean,
    )

    fun extract(pdf: ByteArray): Extraction {
        val graph = runCatching { PdfObjectGraph.parse(pdf) }.getOrNull()
            ?: return Extraction(SlideDeck(), emptyList(), false)
        val pages = graph.pages()
        if (pages.isEmpty()) return Extraction(SlideDeck(), emptyList(), false)

        val sizes = pages.map { boxOf(graph, it) }
        val first = sizes.first()
        val mixed = sizes.any { kotlin.math.abs(it.first - first.first) > 1f || kotlin.math.abs(it.second - first.second) > 1f }

        val pageText = PdfPageText()
        val withoutText = mutableListOf<Int>()

        val slides = pages.indices.map { index ->
            val runs = runCatching { pageText.runs(pdf, index) }.getOrDefault(emptyList())
                .filter { it.text.isNotBlank() }
            if (runs.isEmpty()) {
                withoutText += index
                Slide()
            } else {
                Slide(
                    shapes = runs.map { run ->
                        SlideShape.TextBox(
                            rect = SlideRect(
                                leftPt = run.rect.left,
                                topPt = run.rect.top,
                                // A little wider than measured: the deck will
                                // set this in a different face, and a box sized
                                // to the original clips the last character.
                                widthPt = (run.rect.width * WIDTH_SLACK).coerceAtLeast(run.sizePt),
                                heightPt = run.rect.height.coerceAtLeast(run.sizePt),
                            ),
                            runs = listOf(
                                TextRun(
                                    text = run.text,
                                    bold = run.bold,
                                    italic = run.italic,
                                    sizePt = run.sizePt,
                                    colorRgb = run.colorArgb and 0xFFFFFF,
                                )
                            ),
                            sizePt = run.sizePt,
                            // A line on a page is a line, not a list item. The
                            // marker a real list used is already part of its text.
                            bulleted = false,
                            // And it must not re-wrap: the box is one line tall,
                            // and a substituted font is wider, so wrapping would
                            // push the overflow through the line beneath it.
                            wrap = false,
                        )
                    },
                    title = runs.firstOrNull()?.text.orEmpty().take(MAX_TITLE),
                )
            }
        }

        return Extraction(
            deck = SlideDeck(
                slides = slides,
                widthPt = first.first,
                heightPt = first.second,
            ),
            pagesWithoutText = withoutText,
            mixedPageSizes = mixed,
        )
    }

    /** The page's size in points, resolving a box it inherited from its parent. */
    private fun boxOf(graph: PdfObjectGraph, page: PdfDictionary): Pair<Float, Float> {
        var node: PdfDictionary? = page
        var guard = 0
        while (node != null && guard++ < MAX_DEPTH) {
            val box = graph.array(node["MediaBox"])?.mapNotNull { graph.number(it)?.toFloat() }
            if (box != null && box.size == 4) {
                val width = kotlin.math.abs(box[2] - box[0])
                val height = kotlin.math.abs(box[3] - box[1])
                // A page turned on its side is that shape as a slide too.
                val rotated = ((graph.number(page["Rotate"])?.toInt() ?: 0) % 360 + 360) % 360
                return if (rotated == 90 || rotated == 270) height to width else width to height
            }
            node = graph.dictionary(node["Parent"])
        }
        return SlideDeck.DEFAULT_WIDTH_PT to SlideDeck.DEFAULT_HEIGHT_PT
    }

    private companion object {
        const val MAX_TITLE = 120

        /** Room for a substituted face to be wider than the original. */
        const val WIDTH_SLACK = 1.15f
        const val MAX_DEPTH = 64
    }
}
