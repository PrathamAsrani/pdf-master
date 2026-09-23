package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.DocBlock
import app.pdfmaster.core.model.ParagraphStyle
import app.pdfmaster.core.model.TextAlignment
import app.pdfmaster.core.model.TextRun
import kotlin.math.abs
import kotlin.math.sqrt

/** What one page of a PDF turned out to contain. */
class ExtractedPage(
    val blocks: List<DocBlock>,
    /** False when the page holds no text layer at all — a scan, for instance. */
    val hasText: Boolean,
)

/** The sheet and margins the source page used, so the output can match it. */
class ExtractedGeometry(
    val widthPt: Float,
    val heightPt: Float,
    val leftPt: Float,
    val rightPt: Float,
    val topPt: Float,
    val bottomPt: Float,
)

class ExtractedDocument(
    val pages: List<ExtractedPage>,
    val geometry: ExtractedGeometry? = null,
) {
    val pageCount: Int get() = pages.size
    val pagesWithText: Int get() = pages.count { it.hasText }
    val hasAnyText: Boolean get() = pagesWithText > 0
}

/**
 * Pulls the text back out of a PDF.
 *
 * This is the harder direction by a wide margin, because a PDF does not contain
 * paragraphs. It contains instructions to put a glyph at a coordinate, and the
 * fact that a run of them forms a sentence — let alone a heading, a list or a
 * column — is something a reader infers from where they landed. So the work here
 * is in two halves: decode which characters were drawn, which needs each font's
 * own encoding, and then infer the structure back from the geometry.
 *
 * A page with no text at all is reported rather than guessed at. Every PDF this
 * app exports is exactly that — page images with no text layer — and inventing
 * words for one would be worse than saying there are none, so [ExtractedPage]
 * carries the distinction and the caller falls back to keeping the page image.
 */
class PdfTextExtractor {

    fun extract(bytes: ByteArray): ExtractedDocument {
        val graph = PdfObjectGraph.parse(bytes)
        val rawPages = graph.pages()
        val everyPiece = mutableListOf<Piece>()

        val pages = rawPages.map { page ->
            val rules = mutableListOf<Rule>()
            val pieces = runCatching { readPage(graph, page, rules) }.getOrDefault(emptyList())
            everyPiece += pieces
            if (pieces.isEmpty()) {
                ExtractedPage(emptyList(), hasText = false)
            } else {
                ExtractedPage(reconstruct(pieces, rules), hasText = true)
            }
        }
        return ExtractedDocument(pages, geometryOf(graph, rawPages.firstOrNull(), everyPiece))
    }

    /**
     * The sheet and its margins.
     *
     * The sheet comes from the page's MediaBox — a document set on US Letter
     * must not come back on A4, which changes every line break in it. The
     * margins are measured from where the text actually sits, because a PDF does
     * not record margins at all: it has already applied them.
     */
    private fun geometryOf(
        graph: PdfObjectGraph,
        page: PdfDictionary?,
        pieces: List<Piece>,
    ): ExtractedGeometry? {
        val box = graph.array(page?.get("MediaBox"))?.mapNotNull { graph.number(it)?.toFloat() }
        val width = if (box != null && box.size == 4) abs(box[2] - box[0]) else DEFAULT_WIDTH
        val height = if (box != null && box.size == 4) abs(box[3] - box[1]) else DEFAULT_HEIGHT
        if (width < 72f || height < 72f) return null
        if (pieces.isEmpty()) return ExtractedGeometry(width, height, 72f, 72f, 72f, 72f)

        val left = pieces.minOf { it.x }
        val right = pieces.maxOf { it.endX }
        val top = pieces.maxOf { it.y + it.size }
        val bottom = pieces.minOf { it.y }
        return ExtractedGeometry(
            widthPt = width,
            heightPt = height,
            leftPt = left.coerceIn(18f, width / 3f),
            rightPt = (width - right).coerceIn(18f, width / 3f),
            topPt = (height - top).coerceIn(18f, height / 3f),
            bottomPt = bottom.coerceIn(18f, height / 3f),
        )
    }

    // ---- one page's drawing instructions ------------------------------------

    /** The runs of text on a page, for an editor that needs their geometry. */
    internal fun pieces(graph: PdfObjectGraph, page: PdfDictionary): List<Piece> =
        readPage(graph, page, mutableListOf())

    private fun readPage(
        graph: PdfObjectGraph,
        page: PdfDictionary,
        rules: MutableList<Rule>,
    ): List<Piece> {
        val content = contentBytes(graph, page)
        if (content.isEmpty()) return emptyList()

        val resources = graph.dictionary(page["Resources"])
        val fonts = HashMap<String, PdfFontEncoding>()
        graph.dictionary(resources?.get("Font"))?.entries?.forEach { (name, value) ->
            graph.dictionary(value)?.let { fonts[name] = PdfFontEncoding.from(graph, it) }
        }

        val pieces = mutableListOf<Piece>()
        val interpreter = ContentInterpreter(fonts, pieces, rules)
        interpreter.run(content)
        return pieces
    }

    private fun contentBytes(graph: PdfObjectGraph, page: PdfDictionary): ByteArray {
        val contents = graph.resolve(page["Contents"])
        val streams = when (contents) {
            is PdfStreamObject -> listOf(contents)
            is PdfArrayObject -> contents.items.mapNotNull { graph.resolve(it) as? PdfStreamObject }
            else -> emptyList()
        }
        if (streams.isEmpty()) return ByteArray(0)
        // Joined with a newline: a token must not run into the next stream's.
        return streams.map { graph.decoded(it) }
            .reduce { left, right -> left + '\n'.code.toByte() + right }
    }

    /** One run of characters that was drawn at one place. */
    internal class Piece(
        val text: String,
        /**
         * The glyphs this piece was drawn from, each as what it reads. Kept
         * because a reph is often a piece of its own, and only the line it
         * belongs to can put it back where it was typed.
         */
        val units: List<String> = listOf(text),
        /** Position in the content stream, i.e. the order it was drawn in. */
        val order: Int,
        val x: Float,
        /** Where the pen finished, so the gap to the next piece is a real measurement. */
        val endX: Float,
        val y: Float,
        val size: Float,
        val bold: Boolean,
        val italic: Boolean,
        /** 0xRRGGBB the glyphs were filled with. */
        val color: Int,
        /**
         * Set later, when a thin rectangle turns out to be sitting under this
         * text rather than ruling the page. A PDF has no underline property —
         * every underline in one is a drawn rectangle — so the only way to tell
         * the two apart is where the rectangle is.
         */
        var underline: Boolean = false,
    )

    /** A thin filled rectangle: what a "horizontal line" is in a PDF. */
    private class Rule(val y: Float, val left: Float, val width: Float, val thickness: Float, val color: Int)

    // ---- the content stream -------------------------------------------------

    private class ContentInterpreter(
        private val fonts: Map<String, PdfFontEncoding>,
        private val out: MutableList<Piece>,
        private val rules: MutableList<Rule>,
    ) {
        private var ctm = identity()
        private val stack = ArrayDeque<FloatArray>()
        private var textMatrix = identity()
        private var lineMatrix = identity()

        private var font: PdfFontEncoding? = null
        private var fontSize = 12f
        private var charSpacing = 0f
        private var wordSpacing = 0f
        private var horizontalScale = 1f
        private var leading = 0f
        private var rise = 0f
        private var renderMode = 0

        /** Non-stroking colour, which is what glyphs and filled rectangles take. */
        private var fillColor = 0x000000

        /**
         * The last rectangle described but not yet painted. A PDF says `re` to
         * describe one and only later says how to use it, and the overwhelming
         * majority here are `re W n` — a clip to the whole page. Only the ones
         * that get filled are ink on paper.
         */
        private var pendingRect: FloatArray? = null

        fun run(content: ByteArray) {
            val operands = mutableListOf<PdfObject>()
            var at = 0
            val lexer = ContentLexer(content)

            while (at < content.size) {
                val token = lexer.next(at) ?: break
                at = token.end
                when (val value = token.value) {
                    is PdfObject -> {
                        operands += value
                        if (operands.size > MAX_OPERANDS) operands.removeAt(0)
                    }
                    is String -> {
                        apply(value, operands)
                        operands.clear()
                    }
                }
            }
        }

        private fun apply(operator: String, operands: List<PdfObject>) {
            fun number(index: Int): Float =
                (operands.getOrNull(operands.size - index) as? PdfNumber)?.value?.toFloat() ?: 0f

            when (operator) {
                "q" -> stack.addLast(ctm.copyOf())
                "Q" -> stack.removeLastOrNull()?.let { ctm = it }

                // Colour. Only the non-stroking (lowercase) operators matter:
                // text is filled, not stroked, in every file that matters here.
                "rg" -> if (operands.size >= 3) {
                    fillColor = rgb(number(3), number(2), number(1))
                }
                "g" -> if (operands.isNotEmpty()) {
                    val grey = number(1)
                    fillColor = rgb(grey, grey, grey)
                }
                "k" -> if (operands.size >= 4) {
                    // CMYK to RGB, the naive conversion, which is what a viewer
                    // without a colour profile does anyway.
                    val black = number(1)
                    fillColor = rgb(
                        (1f - number(4)) * (1f - black),
                        (1f - number(3)) * (1f - black),
                        (1f - number(2)) * (1f - black),
                    )
                }
                "sc", "scn" -> when (operands.count { it is PdfNumber }) {
                    1 -> { val v = number(1); fillColor = rgb(v, v, v) }
                    3 -> fillColor = rgb(number(3), number(2), number(1))
                    4 -> {
                        val black = number(1)
                        fillColor = rgb(
                            (1f - number(4)) * (1f - black),
                            (1f - number(3)) * (1f - black),
                            (1f - number(2)) * (1f - black),
                        )
                    }
                    else -> Unit
                }

                "re" -> if (operands.size >= 4) {
                    pendingRect = floatArrayOf(number(4), number(3), number(2), number(1))
                }
                // Painted, so it is a mark on the page rather than a clip.
                "f", "F", "f*", "B", "B*", "b", "b*" -> {
                    pendingRect?.let { addRuleIfLine(it) }
                    pendingRect = null
                }
                "W", "W*", "n", "S", "s" -> pendingRect = null
                "cm" -> if (operands.size >= 6) {
                    ctm = multiply(
                        floatArrayOf(number(6), number(5), number(4), number(3), number(2), number(1)),
                        ctm,
                    )
                }
                "BT" -> { textMatrix = identity(); lineMatrix = identity() }
                "ET" -> Unit
                "Tf" -> {
                    val name = (operands.getOrNull(operands.size - 2) as? PdfNameObject)?.name
                    font = fonts[name]
                    fontSize = number(1)
                }
                "Td" -> if (operands.size >= 2) newLine(number(2), number(1))
                "TD" -> if (operands.size >= 2) {
                    leading = -number(1)
                    newLine(number(2), number(1))
                }
                "Tm" -> if (operands.size >= 6) {
                    lineMatrix = floatArrayOf(number(6), number(5), number(4), number(3), number(2), number(1))
                    textMatrix = lineMatrix.copyOf()
                }
                "T*" -> newLine(0f, -leading)
                "TL" -> leading = number(1)
                "Tc" -> charSpacing = number(1)
                "Tw" -> wordSpacing = number(1)
                "Tz" -> horizontalScale = number(1) / 100f
                "Ts" -> rise = number(1)
                "Tr" -> renderMode = number(1).toInt()
                "Tj" -> (operands.lastOrNull() as? PdfStringObject)?.let { show(it.bytes) }
                "'" -> {
                    newLine(0f, -leading)
                    (operands.lastOrNull() as? PdfStringObject)?.let { show(it.bytes) }
                }
                "\"" -> {
                    wordSpacing = number(3)
                    charSpacing = number(2)
                    newLine(0f, -leading)
                    (operands.lastOrNull() as? PdfStringObject)?.let { show(it.bytes) }
                }
                "TJ" -> {
                    val items = (operands.lastOrNull() as? PdfArrayObject)?.items ?: return
                    for (item in items) {
                        when (item) {
                            is PdfStringObject -> show(item.bytes)
                            // A kern, which the gap between pieces will read as a
                            // space if it is wide enough to be one.
                            is PdfNumber -> advance(
                                -item.value.toFloat() / 1000f * fontSize * horizontalScale,
                            )
                            else -> Unit
                        }
                    }
                }
            }
        }

        /**
         * A filled rectangle that is long and thin is a horizontal line. The
         * page-sized ones are clips and never reach here; a table cell's fill is
         * excluded by the thickness limit.
         */
        private fun addRuleIfLine(rect: FloatArray) {
            val x = rect[0]
            val y = rect[1]
            val width = rect[2]
            val height = rect[3]
            if (width <= 0f || height == 0f) return
            val thickness = abs(height)
            if (thickness > MAX_RULE_THICKNESS || width < MIN_RULE_WIDTH) return
            if (width < thickness * 12f) return

            val topLeft = multiply(floatArrayOf(1f, 0f, 0f, 1f, x, y + height), ctm)
            val topRight = multiply(floatArrayOf(1f, 0f, 0f, 1f, x + width, y + height), ctm)
            rules += Rule(
                y = topLeft[5],
                left = topLeft[4],
                width = abs(topRight[4] - topLeft[4]),
                thickness = thickness,
                color = fillColor,
            )
        }

        private fun rgb(r: Float, g: Float, b: Float): Int {
            fun channel(v: Float) = (v.coerceIn(0f, 1f) * 255f).toInt()
            return (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
        }

        private fun newLine(tx: Float, ty: Float) {
            lineMatrix = multiply(floatArrayOf(1f, 0f, 0f, 1f, tx, ty), lineMatrix)
            textMatrix = lineMatrix.copyOf()
        }

        private fun advance(amount: Float) {
            textMatrix = multiply(floatArrayOf(1f, 0f, 0f, 1f, amount, 0f), textMatrix)
        }

        /**
         * Draws a string and moves the pen past it.
         *
         * The width is taken from the font's own metrics rather than estimated,
         * because a word's end position is the only thing that says whether the
         * next word is a word away or merely kerned. Most writers — this app's
         * own included — never draw a space character at all; they just move the
         * pen. Get the advance wrong and every space in the document disappears.
         */
        private fun show(bytes: ByteArray) {
            // Mode 3 is "invisible": the text layer OCR puts under a scan. It is
            // real text and worth having, so only a clipping-only mode is skipped.
            if (renderMode == 7) return
            val encoding = font ?: return
            // Decoded glyph by glyph, so the script rules can see where each
            // one ended — that boundary is what tells a conjunct from a reph.
            val decoded = encoding.units(bytes)
            val text = ScriptText.toLogicalOrder(decoded)

            val start = textPosition()
            val scale = sqrt(abs(start[0] * start[3] - start[1] * start[2]))
                .takeIf { it > 0f } ?: fontSize

            var width = 0f
            for (code in encoding.codes(bytes)) {
                width += encoding.width(code) / 1000f * fontSize + charSpacing +
                    if (code == 32 && encoding.singleByte) wordSpacing else 0f
            }
            advance(width * horizontalScale)

            if (text.isNotEmpty()) {
                out += Piece(
                    text = text,
                    units = decoded,
                    order = out.size,
                    x = start[4],
                    endX = textPosition()[4],
                    y = start[5],
                    size = scale,
                    bold = encoding.bold,
                    italic = encoding.italic,
                    color = fillColor,
                )
            }
        }

        private fun textPosition(): FloatArray = multiply(
            floatArrayOf(fontSize * horizontalScale, 0f, 0f, fontSize, 0f, rise),
            multiply(textMatrix, ctm),
        )

        private companion object {
            const val MAX_OPERANDS = 64
            const val MAX_RULE_THICKNESS = 6f
            const val MIN_RULE_WIDTH = 40f
        }
    }

    // ---- geometry back into paragraphs --------------------------------------

    /**
     * Turns scattered pieces into paragraphs.
     *
     * Pieces that share a baseline are one line; the gaps between them become
     * spaces when they are wider than a space would be. Lines then become
     * paragraphs wherever the vertical step grows beyond the document's usual
     * one, which is what a blank line between paragraphs actually is once the
     * blank line itself has been thrown away.
     */
    private fun reconstruct(all: List<Piece>, rules: List<Rule>): List<DocBlock> {
        // Drawn space glyphs are dropped and every space is derived from the
        // measured gap instead. Their positions cannot be trusted: real files
        // put a space glyph part-way inside the letter before it, and ordering
        // by that position drops the space into the middle of a word.
        val pieces = all.filter { it.text.isNotBlank() || it.text.length > 1 }
        val lines = groupIntoLines(pieces)
        if (lines.isEmpty()) return emptyList()

        val leftEdge = lines.minOfOrNull { it.left } ?: 0f
        val rightEdge = lines.maxOfOrNull { it.right } ?: 0f

        // Underlines are pulled out of the rules before anything reads a line,
        // because doing so changes what the lines say about themselves.
        val pageRules = separateUnderlines(rules, pieces, rightEdge - leftEdge)

        val bodySize = modalSize(lines)
        val steps = lines.zipWithNext { above, below -> above.y - below.y }.filter { it > 0.1f }
        val normalStep = steps.sorted().getOrNull(steps.size / 2) ?: (bodySize * 1.2f)

        val blocks = mutableListOf<DocBlock>()
        var paragraph = mutableListOf<Line>()
        // Rules are laid back in by vertical position, so the line under a
        // heading stays under that heading.
        val pendingRules = pageRules.sortedByDescending { it.y }.toMutableList()
        // The baseline the previous paragraph ended on, so the space above this
        // one is a measurement off the page rather than a guess from its style.
        var previousBaseline: Float? = null

        fun flush(nextY: Float?) {
            if (paragraph.isEmpty()) return
            val block = paragraphBlock(
                lines = paragraph,
                bodySize = bodySize,
                leftEdge = leftEdge,
                rightEdge = rightEdge,
                previousBaseline = previousBaseline,
            )
            blocks += block
            previousBaseline = paragraph.last().y
            paragraph = mutableListOf()

            // Any rule that sits between this paragraph and the next belongs here.
            val floor = nextY ?: Float.NEGATIVE_INFINITY
            while (pendingRules.isNotEmpty() && pendingRules.first().y > floor) {
                val rule = pendingRules.removeAt(0)
                blocks += DocBlock.Rule(
                    colorRgb = rule.color,
                    thicknessPt = rule.thickness,
                    widthFraction = ((rule.width / (rightEdge - leftEdge)).coerceIn(0.1f, 1f)),
                )
            }
        }

        for ((index, line) in lines.withIndex()) {
            if (line.isBlank) continue
            if (paragraph.isNotEmpty()) {
                val previous = paragraph.last()
                val step = previous.y - line.y

                // The step between the wrapped lines of one paragraph is the
                // leading, and it barely varies; anything appreciably larger is
                // the space between two paragraphs. Measured on a real résumé the
                // two are 12.2pt and 17.2pt against a 12.2pt norm, which is why
                // this sits at 1.22 and not at the 1.45 that merged every
                // section heading into the line beneath it.
                val brokeVertically = step > normalStep * PARAGRAPH_GAP

                // A heading is often only 8% larger than its body text.
                val sizeChanged = abs(line.size - previous.size) >
                    minOf(previous.size, line.size) * SIZE_CHANGE_FRACTION

                val colorChanged = line.color != previous.color

                // Indentation. A line that starts further left than the one
                // above has left that paragraph. A line that starts further
                // right is a hanging indent — but only on the second line, which
                // is where a hanging indent happens.
                val onSecondLine = paragraph.size == 1
                val dedented = line.left < previous.left - INDENT_TOLERANCE
                val indented = line.left > previous.left + INDENT_TOLERANCE && !onSecondLine

                val startsList = line.text.startsWithListMarker(
                    indented = line.left - leftEdge >= SUB_BULLET_MIN_INDENT,
                )

                if (brokeVertically || sizeChanged || colorChanged ||
                    dedented || indented || startsList
                ) {
                    flush(line.y)
                }
            }
            paragraph += line
            if (index == lines.lastIndex) flush(null)
        }
        flush(null)
        return normaliseListIndents(blocks)
    }

    /**
     * Turns each list item's measured indent into a list *level*.
     *
     * The measurement is where the marker was drawn on the page, and that is the
     * wrong thing to keep for a list. A résumé that sets its certificates in two
     * columns draws the right-hand ones four inches in; carried across literally
     * that becomes a four-inch indent in a document that no longer has two
     * columns, and the list looks broken. What the reader means by those items is
     * that they are siblings — the same bullet at the same depth.
     *
     * So depth comes from the marker's shape, which is how these documents are
     * authored in the first place: Word's own levels are a filled bullet, then a
     * hollow "o", then a square. A measured indent only refines that, and only
     * when the *same* marker appears at clearly different depths, which is a
     * genuine nested list rather than a second column.
     */
    private fun normaliseListIndents(blocks: List<DocBlock>): List<DocBlock> {
        val lists = blocks.filterIsInstance<DocBlock.Text>().filter { it.style.isList }
        if (lists.isEmpty()) return blocks

        // Distinct indents per marker shape, so columns of one list collapse
        // together while a real sub-list still separates.
        val depthsByMarker = lists.groupBy { markerDepth(it.marker) }
            .mapValues { (_, group) ->
                group.map { it.indentPt }.distinct().sorted()
                    .fold(mutableListOf<Float>()) { clusters, value ->
                        if (clusters.isEmpty() || value - clusters.last() > NESTING_STEP) {
                            clusters += value
                        }
                        clusters
                    }
            }

        return blocks.map { block ->
            if (block !is DocBlock.Text || !block.style.isList) return@map block
            val base = markerDepth(block.marker)
            val clusters = depthsByMarker[base].orEmpty()
            val rank = clusters.indexOfLast { block.indentPt >= it - 0.01f }.coerceAtLeast(0)
            // Only a *small* step to the right is a nesting level. A résumé that
            // sets its certificates in two columns puts the second one inches
            // over, and reading that as a sub-list is how a flat list of
            // siblings comes out as an alternating staircase.
            val offset = block.indentPt - (clusters.firstOrNull() ?: 0f)
            val extra = if (offset <= MAX_NESTING_OFFSET) rank else 0
            block.copy(
                indent = (base + extra.coerceAtMost(MAX_EXTRA_DEPTH)).coerceIn(0, MAX_LIST_DEPTH),
                // Cleared so the writer uses the level's own step, which is what
                // makes every sibling line up.
                indentPt = 0f,
            )
        }
    }

    /** Word's convention: filled bullet, hollow "o", then a square or a dash. */
    private fun markerDepth(marker: String): Int = when (marker.firstOrNull()) {
        null -> 0
        '•', '●', '·', '§' -> 0
        'o', 'O', '◦', '○' -> 1
        '▪', '■', '‣', '⁃', '-', '–' -> 2
        else -> 0
    }

    /**
     * Tells the lines that rule a page from the ones that underline a word.
     *
     * Both are the same thing in a PDF — a thin filled rectangle — and a résumé
     * has plenty of each: a rule under every section heading, and an underline
     * under every link in the contact line. Treated alike, the underlines come
     * out of the converter as full-width horizontal lines scattered down the
     * document, which is one of the loudest ways a conversion looks wrong.
     *
     * The test is position, not size alone. An underline sits just below the
     * baseline of the text it belongs to and is no wider than that text; a rule
     * spans the measure and has nothing directly above it whose width it matches.
     * Matched rectangles are handed to the text as an underline, which is where
     * that information belonged in the first place.
     */
    private fun separateUnderlines(
        rules: List<Rule>,
        pieces: List<Piece>,
        measure: Float,
    ): List<Rule> {
        if (rules.isEmpty()) return rules
        val kept = mutableListOf<Rule>()

        for (rule in rules) {
            // A line across most of the measure is a rule whatever sits above it.
            if (measure > 0f && rule.width >= measure * RULE_WIDTH_FRACTION) {
                kept += rule
                continue
            }

            val ruleRight = rule.left + rule.width
            val covered = pieces.filter { piece ->
                val drop = piece.y - rule.y
                if (drop < 0f || drop > piece.size * UNDERLINE_DROP) return@filter false
                val overlap = minOf(piece.endX, ruleRight) - maxOf(piece.x, rule.left)
                overlap > 0f && overlap >= minOf(rule.width, piece.endX - piece.x) * UNDERLINE_OVERLAP
            }

            if (covered.isEmpty()) {
                kept += rule
            } else {
                covered.forEach { it.underline = true }
            }
        }
        return kept
    }

    /**
     * One paragraph, keeping the appearance of each stretch of text inside it.
     *
     * The runs are not flattened. A résumé line is "Software Engineer" in bold
     * followed by a date in regular, and a section heading is 11pt navy where the
     * body around it is 10pt black — collapsing either to a single run is what
     * makes a converted document arrive looking like a text file.
     */
    private fun paragraphBlock(
        lines: List<Line>,
        bodySize: Float,
        leftEdge: Float,
        rightEdge: Float,
        previousBaseline: Float?,
    ): DocBlock {
        val size = lines.maxOf { it.size }
        val plain = lines.joinToString(" ") { it.text.trim() }.replace(Regex("\\s+"), " ").trim()

        val firstLeft = lines[0].left
        // Where the wrapped lines start. That, not the first line, is the
        // paragraph's indent: a bullet's first line hangs to the left of it.
        val bodyLeft = if (lines.size > 1) lines.drop(1).minOf { it.left } else firstLeft
        val indentFromMargin = (bodyLeft - leftEdge).coerceAtLeast(0f)

        val marker = plain.listMarker(indented = indentFromMargin >= SUB_BULLET_MIN_INDENT)
        val style: ParagraphStyle
        if (marker != null) {
            style = if (marker.first().isDigit()) ParagraphStyle.NUMBERED else ParagraphStyle.BULLET
        } else {
            val ratio = size / bodySize.coerceAtLeast(0.01f)
            val bold = lines.all { it.bold }
            style = when {
                ratio >= 1.6f -> ParagraphStyle.TITLE
                ratio >= 1.35f -> ParagraphStyle.HEADING_1
                ratio >= 1.18f -> ParagraphStyle.HEADING_2
                ratio >= 1.08f -> ParagraphStyle.HEADING_3
                bold && plain.length <= 80 -> ParagraphStyle.HEADING_3
                else -> ParagraphStyle.BODY
            }
        }

        // Runs, joined across lines, with the list marker taken off the front —
        // it is carried separately so it can be drawn as a marker rather than
        // sitting inside the text where it cannot be indented or aligned.
        val runs = mutableListOf<TextRun>()
        for ((index, line) in lines.withIndex()) {
            if (index > 0) {
                val like = runs.lastOrNull()
                runs += TextRun(
                    text = " ",
                    bold = like?.bold ?: false,
                    italic = like?.italic ?: false,
                    sizePt = like?.sizePt ?: line.size,
                    colorRgb = like?.colorRgb ?: TextRun.NO_COLOR,
                )
            }
            runs += line.runs
        }
        val merged = mergeRuns(dropLeading(runs, marker?.length ?: 0).trimLeadingBlank())

        val measure = (rightEdge - leftEdge).coerceAtLeast(1f)
        // Centring has to be *proved*, not merely consistent with the margins.
        // A short sub-bullet sitting in the middle of the measure looks centred
        // by these numbers alone, and a document sprinkled with centred bullets
        // is exactly what "unformatted" looks like. So: never a list item, and
        // only a line short enough that centring it was plausibly deliberate.
        val leftGap = lines[0].left - leftEdge
        val rightGap = rightEdge - lines[0].right
        val centred = lines.size == 1 &&
            marker == null &&
            (lines[0].right - lines[0].left) < measure * 0.7f &&
            abs(leftGap - rightGap) < measure * 0.06f &&
            leftGap > measure * 0.12f

        // The space above, measured: the drop from the last baseline of the
        // previous paragraph, less the line this one occupies. Style defaults
        // are what made every gap in the document the same size regardless of
        // what the page did.
        val lineHeight = size * LINE_HEIGHT_RATIO
        val spaceBefore = previousBaseline
            ?.let { (it - lines[0].y - lineHeight).coerceIn(0f, MAX_SPACE_POINTS) }
            ?: 0f

        return DocBlock.Text(
            runs = merged,
            style = style,
            alignment = if (centred) TextAlignment.CENTER else TextAlignment.START,
            // A centred line's left edge is a consequence of the centring, not an
            // indent. Recording both indents it and then centres what is left,
            // which walks the whole header off to the right.
            spaceBeforePt = quantiseSpacing(spaceBefore),
            // All of the measured space goes above, because Word adds the space
            // below one paragraph to the space above the next and counting it
            // twice would double every gap in the document.
            spaceAfterPt = 0f,
            hasRightTab = lines.any { it.hasTab },
            indentPt = if (centred) 0f else indentFromMargin.coerceAtMost(measure * 0.5f),
            marker = marker.orEmpty(),
            hangingIndentPt = (bodyLeft - firstLeft).coerceIn(0f, measure * 0.3f),
        )
    }

    /**
     * Rounds measured space to a few consistent steps.
     *
     * Carrying the exact gap through gives every paragraph its own spacing —
     * 23pt here, 6pt there, 30pt below — which is precisely how a converted
     * document reads as machine output rather than as a document. Typesetting
     * uses a small number of repeated values, so this snaps to them.
     */
    private fun quantiseSpacing(points: Float): Float = when {
        points < 3f -> 0f
        points < 9f -> 4f
        points < 16f -> 8f
        else -> 12f
    }

    /** Drops the whitespace left behind when a list marker is taken off. */
    private fun List<TextRun>.trimLeadingBlank(): List<TextRun> {
        var index = 0
        while (index < size && this[index].text.isBlank()) index++
        if (index == 0) return this
        val rest = drop(index).toMutableList()
        if (rest.isEmpty()) return this
        rest[0] = rest[0].copy(text = rest[0].text.trimStart())
        return rest
    }

    /** Removes [count] characters from the front of a run list. */
    private fun dropLeading(runs: List<TextRun>, count: Int): List<TextRun> {
        if (count <= 0) return runs
        var left = count
        val out = mutableListOf<TextRun>()
        for (run in runs) {
            if (left <= 0) { out += run; continue }
            if (run.text.length <= left) { left -= run.text.length; continue }
            out += run.copy(text = run.text.substring(left))
            left = 0
        }
        return out
    }

    /** Joins neighbouring runs that look identical, so the writer emits less. */
    private fun mergeRuns(runs: List<TextRun>): List<TextRun> {
        val out = mutableListOf<TextRun>()
        for (run in adoptGaps(runs)) {
            if (run.text.isEmpty()) continue
            val last = out.lastOrNull()
            if (last != null && last.bold == run.bold && last.italic == run.italic &&
                last.underline == run.underline && last.colorRgb == run.colorRgb &&
                abs(last.sizePt - run.sizePt) < 0.3f
            ) {
                out[out.size - 1] = last.copy(text = last.text + run.text)
            } else {
                out += run
            }
        }
        return out.ifEmpty { listOf(TextRun("")) }
    }

    /**
     * Gives every recovered space and tab the appearance of the text around it.
     *
     * The gaps are not in the file — they are inferred from measured advances,
     * so they arrive carrying nothing. Left that way, "Software Engineer" set in
     * bold comes out as three runs: bold, a default-sized plain space, bold. The
     * space is the damage. It is written at the default size with no weight, so
     * Word breaks the line differently around it and the whole document reads as
     * though the formatting were applied at random. Taking the appearance of the
     * neighbour on the left (or the right, at the start of a paragraph) lets the
     * three collapse into one run that says what the source said.
     */
    private fun adoptGaps(runs: List<TextRun>): List<TextRun> {
        if (runs.none { it.text.isNotEmpty() && it.text.isBlank() }) return runs
        return runs.mapIndexed { index, run ->
            if (run.text.isEmpty() || run.text.isNotBlank()) return@mapIndexed run
            val neighbour = (index - 1 downTo 0).firstNotNullOfOrNull { runs[it].takeIf { r -> r.text.isNotBlank() } }
                ?: (index + 1 until runs.size).firstNotNullOfOrNull { runs[it].takeIf { r -> r.text.isNotBlank() } }
                ?: return@mapIndexed run
            run.copy(
                bold = neighbour.bold,
                italic = neighbour.italic,
                underline = neighbour.underline,
                sizePt = neighbour.sizePt,
                colorRgb = neighbour.colorRgb,
            )
        }
    }

    private fun modalSize(lines: List<Line>): Float {
        val weights = HashMap<Int, Int>()
        for (line in lines) {
            val bucket = (line.size * 2).toInt()
            weights[bucket] = (weights[bucket] ?: 0) + line.text.length
        }
        val bucket = weights.maxByOrNull { it.value }?.key ?: return 11f
        return (bucket / 2f).coerceAtLeast(1f)
    }

    /**
     * Left to right, but tolerant of glyphs that sit on top of each other.
     *
     * Sorting on the raw x is wrong when two glyphs overlap — a hyphen drawn
     * across the "l" of "Channel-Partner" has the smaller x of the two and
     * sorting swaps them. Positions are therefore compared at the resolution
     * that actually separates one character from the next, and anything closer
     * than that keeps the order it was drawn in, which is the order it was
     * written in.
     */
    /**
     * The pieces of a page gathered into the lines a reader sees.
     *
     * Shared with the editor, which needs the same lines with their geometry so
     * a tap can land on one and change it. Doing it twice would mean two sets
     * of rules for what a line is, and they would drift apart.
     */
    internal fun lines(graph: PdfObjectGraph, page: PdfDictionary): List<Line> =
        groupIntoLines(pieces(graph, page).filter { it.text.isNotBlank() || it.text.length > 1 })

    private fun groupIntoLines(pieces: List<Piece>): List<Line> {
        val sorted = pieces.sortedWith(compareByDescending<Piece> { it.y }.thenBy { it.x })
        val lines = mutableListOf<Line>()
        var current = mutableListOf<Piece>()

        for (piece in sorted) {
            val reference = current.firstOrNull()
            if (reference == null || abs(piece.y - reference.y) <= reference.size * LINE_TOLERANCE) {
                current += piece
            } else {
                lines += Line(inReadingOrder(current))
                current = mutableListOf(piece)
            }
        }
        if (current.isNotEmpty()) lines += Line(inReadingOrder(current))
        return lines
    }

    private fun inReadingOrder(pieces: List<Piece>): List<Piece> {
        val threshold = (pieces.minOfOrNull { it.size } ?: 11f).times(OVERLAP_FRACTION)
            .coerceAtLeast(0.4f)
        val byPosition = pieces.sortedBy { it.x }

        // Positions are clustered by proximity rather than rounded to a grid:
        // two glyphs 0.4pt apart can still land either side of a grid line, and
        // then the overlap this is here to absorb slips through anyway.
        val cluster = IntArray(byPosition.size)
        var group = 0
        for (index in byPosition.indices) {
            if (index > 0 && byPosition[index].x - byPosition[index - 1].x > threshold) group++
            cluster[index] = group
        }

        // Total order, so no sort contract is at risk: cluster first, then the
        // order the glyphs were drawn in — which is the order they were typed.
        return byPosition.indices
            .sortedWith(compareBy({ cluster[it] }, { byPosition[it].order }))
            .map { byPosition[it] }
    }

    internal class Line(private val pieces: List<Piece>) {

        /**
         * The line broken where the gaps are too wide to be spaces.
         *
         * A paragraph wants the whole line; an editor wants the columns apart,
         * because "Software Engineer" and the date at the other edge of the
         * page are two different things to tap, and replacing one must not
         * erase the other.
         */
        fun columns(): List<Line> {
            val out = mutableListOf<MutableList<Piece>>()
            var previousEnd = Float.NaN
            for (piece in pieces) {
                val gap = if (previousEnd.isNaN()) 0f else piece.x - previousEnd
                if (out.isEmpty() || gap > piece.size * COLUMN_GAP) {
                    out += mutableListOf(piece)
                } else {
                    out.last() += piece
                }
                previousEnd = maxOf(previousEnd.takeIf { !it.isNaN() } ?: piece.endX, piece.endX)
            }
            return out.map { Line(it) }
        }

        val y: Float get() = pieces.firstOrNull()?.y ?: 0f
        val size: Float get() = pieces.maxOfOrNull { it.size } ?: 11f
        val left: Float get() = pieces.minOfOrNull { it.x } ?: 0f
        val right: Float get() = pieces.maxOfOrNull { it.endX } ?: 0f
        val bold: Boolean get() = pieces.isNotEmpty() && pieces.all { it.bold || it.text.isBlank() }
        val italic: Boolean get() = pieces.isNotEmpty() && pieces.all { it.italic || it.text.isBlank() }

        /** The colour most of the line is set in, used to split paragraphs. */
        val color: Int get() = pieces.groupingBy { it.color }.eachCount()
            .maxByOrNull { it.value }?.key ?: 0

        val isBlank: Boolean get() = text.isBlank()

        private companion object {
            /** Three type sizes of white space is a column, not a word space. */
            const val COLUMN_GAP = 3f
        }

        /**
         * The line as runs, each keeping the size, weight and colour it was
         * drawn with. Spaces between pieces come from the measured gap, since
         * most writers move the pen instead of drawing a space.
         */
        val runs: List<TextRun> by lazy {
            val out = mutableListOf<TextRun>()
            var previousEnd = Float.NaN
            for (piece in pieces) {
                val gap = if (previousEnd.isNaN()) 0f else piece.x - previousEnd
                val alreadySpaced = (out.lastOrNull()?.text?.endsWith(" ") ?: false) ||
                    piece.text.startsWith(" ")
                if (!previousEnd.isNaN() && !alreadySpaced) {
                    // The space inherits the appearance of the text before it.
                    // A space carries no visible weight or colour of its own, and
                    // giving it defaults instead would stop it merging with its
                    // neighbours — leaving one run per word in the output.
                    val like = out.lastOrNull()
                    fun spacer(text: String) = TextRun(
                        text = text,
                        bold = like?.bold ?: false,
                        italic = like?.italic ?: false,
                        sizePt = like?.sizePt ?: piece.size,
                        colorRgb = like?.colorRgb ?: TextRun.NO_COLOR,
                    )
                    // A gap this wide was set with a tab stop, not spaces. Keeping
                    // it as a tab is what holds a résumé's dates against the right
                    // margin instead of letting them drift when the text reflows.
                    if (gap > piece.size * TAB_GAP_EMS) {
                        out += spacer("\t")
                    } else if (gap > piece.size * SPACE_GAP) {
                        out += spacer(" ")
                    }
                }
                out += TextRun(
                    text = piece.text,
                    bold = piece.bold,
                    italic = piece.italic,
                    underline = piece.underline,
                    sizePt = piece.size,
                    colorRgb = if (piece.color == 0x000000) TextRun.NO_COLOR else piece.color,
                )
                previousEnd = piece.endX
            }
            out
        }

        /**
         * The line as it was written. Glyphs come off the page in drawing
         * order, which for Devanagari and for right-to-left scripts is not the
         * order anyone typed them in — see [ScriptText].
         */
        val text: String by lazy {
            val drawn = runs.joinToString("") { it.text }
            if (ScriptText.isRightToLeft(drawn)) {
                reversedPieces()
            } else {
                // Reordered across the whole line, not piece by piece: a reph
                // is frequently drawn as a piece of its own, and it belongs in
                // front of a syllable that another piece drew. The gaps between
                // pieces still become spaces, because most writers move the pen
                // instead of drawing one.
                ScriptText.toLogicalOrder(spacedUnits())
            }
        }

        /** Every glyph of the line in order, with the measured gaps as spaces. */
        private fun spacedUnits(): List<String> {
            val out = mutableListOf<String>()
            var previousEnd = Float.NaN
            for (piece in pieces) {
                val gap = if (previousEnd.isNaN()) 0f else piece.x - previousEnd
                val alreadySpaced = (out.lastOrNull()?.endsWith(" ") ?: false) ||
                    piece.text.startsWith(" ")
                if (!previousEnd.isNaN() && !alreadySpaced && gap > piece.size * SPACE_GAP) {
                    out += if (gap > piece.size * TAB_GAP_EMS) "\t" else " "
                }
                out += piece.units
                previousEnd = piece.endX
            }
            return out
        }

        /** An Arabic or Hebrew line reads from the right, so its pieces do too. */
        private fun reversedPieces(): String = pieces.reversed().joinToString("") { it.text }

        /** True when a tab was recovered, so the paragraph needs a tab stop. */
        val hasTab: Boolean get() = runs.any { it.text == "\t" }
    }

    private companion object {
        const val LINE_TOLERANCE = 0.35f
        /**
         * A vertical step this many times the document's usual one is the space
         * between two paragraphs rather than the leading inside one.
         *
         * Measured on a dense real résumé: 12.1–12.8pt between the wrapped lines
         * of a paragraph, 15.5–20.8pt between paragraphs, against a 12.2pt norm.
         * The old 1.45 sat above the whole second group, so every section
         * heading was swallowed by the line beneath it.
         */
        const val PARAGRAPH_GAP = 1.22f
        const val DEFAULT_WIDTH = 595f
        const val DEFAULT_HEIGHT = 842f

        /** Indents further apart than this are a real nesting level, not a column. */
        const val NESTING_STEP = 26f
        const val MAX_EXTRA_DEPTH = 1

        /** Further right than this is another column, not a deeper level. */
        const val MAX_NESTING_OFFSET = 72f
        const val MAX_LIST_DEPTH = 3

        /** A gap this many type sizes wide was a tab stop, not spaces. */
        const val TAB_GAP_EMS = 4f

        /** A rectangle at least this much of the measure is ruling the page. */
        const val RULE_WIDTH_FRACTION = 0.5f

        /** Two type sizes this different are two different sizes. */
        const val SIZE_CHANGE_FRACTION = 0.06f

        /** Left edges within this many points of each other are the same edge. */
        const val INDENT_TOLERANCE = 1.5f

        /** How tall a line of a given type size is, for measuring the gaps. */
        const val LINE_HEIGHT_RATIO = 1.2f

        /** More space than this above a paragraph is a misread, not a layout. */
        const val MAX_SPACE_POINTS = 60f

        /**
         * A lone "o" is Word's second-level bullet, and it arrives in a PDF as
         * the letter. It is only read as a marker on an indented line: at the
         * margin it is far more likely to be a word.
         */
        const val SUB_BULLET_MIN_INDENT = 18f

        /** An underline sits no further than this below the baseline, in type sizes. */
        const val UNDERLINE_DROP = 0.3f

        /** How much of the shorter of the two has to overlap for it to be an underline. */
        const val UNDERLINE_OVERLAP = 0.5f

        /** A gap this much of the type size apart was a space, not a kern. */
        const val SPACE_GAP = 0.14f

        /**
         * Positions within this fraction of the type size are treated as one
         * slot and keep the order they were drawn in. Sized to be roughly a
         * character wide: inside a word the drawn order is the right one, while
         * the wider gaps between words and columns still order by position.
         */
        const val OVERLAP_FRACTION = 0.35f

        val LIST_MARKER = Regex("^([•·●▪‣⁃◦§-]|\\d{1,3}[.)])\\s+")

        /** Word's own second-level bullet, which is the letter o in Courier. */
        val SUB_BULLET = Regex("^o\\s+")

        /** The marker this line starts with, without its trailing space. */
        fun String.listMarker(indented: Boolean): String? =
            LIST_MARKER.find(this)?.value?.trimEnd()
                ?: SUB_BULLET.find(this)?.value?.trimEnd()?.takeIf { indented }

        fun String.startsWithListMarker(indented: Boolean): Boolean =
            listMarker(indented) != null
    }
}

// ---- matrices ---------------------------------------------------------------

internal fun identity() = floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f)

internal fun multiply(m: FloatArray, n: FloatArray) = floatArrayOf(
    m[0] * n[0] + m[1] * n[2],
    m[0] * n[1] + m[1] * n[3],
    m[2] * n[0] + m[3] * n[2],
    m[2] * n[1] + m[3] * n[3],
    m[4] * n[0] + m[5] * n[2] + n[4],
    m[4] * n[1] + m[5] * n[3] + n[5],
)

// ---- content stream lexing --------------------------------------------------

/**
 * A content stream is the same syntax as the file's objects with operators mixed
 * in, so this reuses nothing and stays small: values come back as [PdfObject],
 * operators as [String].
 */
internal class ContentLexer(private val bytes: ByteArray) {

    class Token(val value: Any, val end: Int)

    fun next(from: Int): Token? {
        var at = from
        while (at < bytes.size && (isWhitespace(bytes[at]) || bytes[at] == '%'.code.toByte())) {
            if (bytes[at] == '%'.code.toByte()) {
                while (at < bytes.size && bytes[at] != '\n'.code.toByte()) at++
            } else {
                at++
            }
        }
        if (at >= bytes.size) return null

        return when (bytes[at].toInt().toChar()) {
            '/', '(', '[', '<' -> {
                val parsed = PdfContentValue.parse(bytes, at) ?: return Token("", at + 1)
                Token(parsed.first, parsed.second)
            }
            ']', '>', ')', '{', '}' -> Token("", at + 1)
            else -> {
                val begin = at
                while (at < bytes.size && isRegular(bytes[at])) at++
                if (at == begin) return Token("", begin + 1)
                val text = String(bytes, begin, at - begin, Charsets.ISO_8859_1)
                val number = text.toDoubleOrNull()
                if (number != null) Token(PdfNumber(number), at) else Token(text, at)
            }
        }
    }
}

/** Values inside a content stream, which never contain indirect references. */
internal object PdfContentValue {
    fun parse(bytes: ByteArray, at: Int): Pair<PdfObject, Int>? =
        runCatching { ValueParser(bytes).parse(at) }.getOrNull()

    private class ValueParser(private val bytes: ByteArray) {
        fun parse(start: Int): Pair<PdfObject, Int> {
            var at = start
            while (at < bytes.size && isWhitespace(bytes[at])) at++
            if (at >= bytes.size) return PdfNull to at
            return when (bytes[at].toInt().toChar()) {
                '/' -> {
                    at++
                    val begin = at
                    while (at < bytes.size && isRegular(bytes[at])) at++
                    PdfNameObject(decodeName(String(bytes, begin, at - begin, Charsets.ISO_8859_1))) to at
                }
                '(' -> literal(at)
                '<' -> if (bytes.getOrNull(at + 1) == '<'.code.toByte()) dictionary(at) else hex(at)
                '[' -> {
                    at++
                    val items = mutableListOf<PdfObject>()
                    while (at < bytes.size) {
                        while (at < bytes.size && isWhitespace(bytes[at])) at++
                        if (at >= bytes.size || bytes[at] == ']'.code.toByte()) { at++; break }
                        val (item, after) = parse(at)
                        if (after <= at) { at++; continue }
                        items += item
                        at = after
                    }
                    PdfArrayObject(items) to at
                }
                else -> {
                    val begin = at
                    while (at < bytes.size && isRegular(bytes[at])) at++
                    val text = String(bytes, begin, at - begin, Charsets.ISO_8859_1)
                    (text.toDoubleOrNull()?.let { PdfNumber(it) } ?: PdfNull) to at
                }
            }
        }

        private fun dictionary(start: Int): Pair<PdfObject, Int> {
            var at = start + 2
            val entries = LinkedHashMap<String, PdfObject>()
            while (at < bytes.size) {
                while (at < bytes.size && isWhitespace(bytes[at])) at++
                if (at + 1 < bytes.size && bytes[at] == '>'.code.toByte() &&
                    bytes[at + 1] == '>'.code.toByte()
                ) { at += 2; break }
                if (at >= bytes.size || bytes[at] != '/'.code.toByte()) { at++; continue }
                val (key, afterKey) = parse(at)
                val (value, afterValue) = parse(afterKey)
                if (key is PdfNameObject) entries[key.name] = value
                at = if (afterValue > afterKey) afterValue else afterKey + 1
            }
            return PdfDictionary(entries) to at
        }

        private fun literal(start: Int): Pair<PdfObject, Int> {
            var at = start + 1
            var depth = 1
            val out = java.io.ByteArrayOutputStream()
            while (at < bytes.size) {
                when (bytes[at].toInt().toChar()) {
                    '\\' -> {
                        at++
                        when (val escaped = bytes.getOrNull(at)?.toInt()?.toChar() ?: ' ') {
                            'n' -> out.write('\n'.code)
                            'r' -> out.write('\r'.code)
                            't' -> out.write('\t'.code)
                            'b' -> out.write('\b'.code)
                            'f' -> out.write(12)
                            '\n', '\r' -> Unit
                            in '0'..'7' -> {
                                var value = 0
                                var digits = 0
                                while (digits < 3 && (bytes.getOrNull(at)?.toInt()?.toChar() ?: ' ') in '0'..'7') {
                                    value = value * 8 + (bytes[at].toInt() - '0'.code)
                                    at++; digits++
                                }
                                at--
                                out.write(value and 0xFF)
                            }
                            else -> out.write(escaped.code)
                        }
                        at++
                    }
                    '(' -> { depth++; out.write('('.code); at++ }
                    ')' -> {
                        depth--; at++
                        if (depth == 0) return PdfStringObject(out.toByteArray()) to at
                        out.write(')'.code)
                    }
                    else -> { out.write(bytes[at].toInt() and 0xFF); at++ }
                }
            }
            return PdfStringObject(out.toByteArray()) to at
        }

        private fun hex(start: Int): Pair<PdfObject, Int> {
            var at = start + 1
            val digits = StringBuilder()
            while (at < bytes.size && bytes[at] != '>'.code.toByte()) {
                val character = bytes[at].toInt().toChar()
                if (!character.isWhitespace()) digits.append(character)
                at++
            }
            at++
            if (digits.length % 2 == 1) digits.append('0')
            val out = ByteArray(digits.length / 2)
            for (i in out.indices) out[i] = (digits.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: 0).toByte()
            return PdfStringObject(out) to at
        }

        private fun decodeName(raw: String): String = buildString {
            var i = 0
            while (i < raw.length) {
                if (raw[i] == '#' && i + 2 < raw.length) {
                    val hex = raw.substring(i + 1, i + 3).toIntOrNull(16)
                    if (hex != null) { append(hex.toChar()); i += 3; continue }
                }
                append(raw[i]); i++
            }
        }
    }
}
