package app.pdfmaster.core.pdf

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Takes drawing back out of a page.
 *
 * The page's content stream is read operator by operator, the position of
 * everything it draws is worked out, and anything inside a removed area is
 * simply not written to the new stream. What comes out has no text under a
 * box and no image behind a rectangle: the ink is gone, so a reader, a search,
 * a copy-and-paste and a text extractor all agree it was never there.
 *
 * Painting a white rectangle over the words would have been ten lines. It also
 * would have been a lie — the text stays in the file, selectable and
 * searchable, which is how redactions end up in the newspapers.
 *
 * What it does not reach: drawing inside a Form XObject, which is a page within
 * a page, and inline images. Both are left alone rather than half-removed, and
 * [Result.missed] says when that happened so the UI can be honest about it.
 */
internal class PdfContentEraser(
    private val graph: PdfObjectGraph,
    private val resources: PdfDictionary?,
    /** Areas to clear, in page space (PDF units, origin bottom-left). */
    private val areas: List<FloatArray>,
    /**
     * Whether filled shapes inside the area go too.
     *
     * Off by default, and that is the important part: the coloured band behind
     * a heading, the tint of a table cell and the rule under a title are all
     * just filled rectangles, and taking them out with the words leaves a white
     * hole where the design was. Erasing text means erasing text; the page it
     * sat on stays exactly as it was drawn.
     */
    private val removeShapes: Boolean = false,
) {

    class Result(val content: ByteArray, val removed: Int, val missed: Boolean)

    private val fonts = HashMap<String, PdfFontEncoding>()
    private val out = StringBuilder()
    private var removed = 0
    private var missed = false

    // Graphics state.
    private var ctm = identity()
    private val stack = ArrayDeque<State>()
    private var textMatrix = identity()
    private var lineMatrix = identity()
    private var font: PdfFontEncoding? = null
    private var fontSize = 12f
    private var charSpacing = 0f
    private var wordSpacing = 0f
    private var horizontalScale = 1f
    private var leading = 0f
    private var rise = 0f

    /** Path construction is buffered until the paint operator decides its fate. */
    private val pathBuffer = StringBuilder()
    private var pathBox: FloatArray? = null
    private var pathClips = false
    private var inPath = false

    private class State(
        val ctm: FloatArray,
        val font: PdfFontEncoding?,
        val fontSize: Float,
        val charSpacing: Float,
        val wordSpacing: Float,
        val horizontalScale: Float,
        val leading: Float,
        val rise: Float,
    )

    init {
        graph.dictionary(resources?.get("Font"))?.entries?.forEach { (name, value) ->
            graph.dictionary(value)?.let { fonts[name] = PdfFontEncoding.from(graph, it) }
        }
    }

    fun run(content: ByteArray): Result {
        val lexer = ContentLexer(content)
        val operands = mutableListOf<PdfObject>()
        var at = 0

        while (at < content.size) {
            val token = lexer.next(at) ?: break
            at = token.end
            when (val value = token.value) {
                is PdfObject -> {
                    operands += value
                    if (operands.size > MAX_OPERANDS) operands.removeAt(0)
                }
                is String -> {
                    if (value == "BI") {
                        // An inline image carries binary data the lexer cannot
                        // read past; copy it through verbatim.
                        val end = endOfInlineImage(content, at)
                        out.append(String(content, at - 2, end - at + 2, Charsets.ISO_8859_1)).append('\n')
                        missed = true
                        at = end
                        operands.clear()
                        continue
                    }
                    apply(value, operands)
                    operands.clear()
                }
            }
        }
        return Result(out.toString().toByteArray(Charsets.ISO_8859_1), removed, missed)
    }

    private fun apply(operator: String, operands: List<PdfObject>) {
        fun number(index: Int): Float =
            (operands.getOrNull(operands.size - index) as? PdfNumber)?.value?.toFloat() ?: 0f

        // Path construction is held back until its paint operator arrives.
        if (operator in PATH_CONSTRUCTION) {
            inPath = true
            notePath(operator, operands)
            appendTo(pathBuffer, operator, operands)
            return
        }
        if (operator == "W" || operator == "W*") {
            pathClips = true
            appendTo(pathBuffer, operator, operands)
            return
        }
        if (inPath && operator in PATH_PAINT) {
            appendTo(pathBuffer, operator, operands)
            val box = pathBox
            // A clipping path shapes everything drawn after it, so it always stays.
            val gone = removeShapes && !pathClips && box != null && operator != "n" && covered(box)
            if (gone) removed++ else out.append(pathBuffer)
            pathBuffer.setLength(0)
            pathBox = null
            pathClips = false
            inPath = false
            return
        }

        when (operator) {
            "q" -> {
                stack.addLast(State(ctm.copyOf(), font, fontSize, charSpacing, wordSpacing, horizontalScale, leading, rise))
                emit(operator, operands)
            }
            "Q" -> {
                stack.removeLastOrNull()?.let {
                    ctm = it.ctm
                    font = it.font
                    fontSize = it.fontSize
                    charSpacing = it.charSpacing
                    wordSpacing = it.wordSpacing
                    horizontalScale = it.horizontalScale
                    leading = it.leading
                    rise = it.rise
                }
                emit(operator, operands)
            }
            "cm" -> {
                if (operands.size >= 6) {
                    ctm = multiply(
                        floatArrayOf(number(6), number(5), number(4), number(3), number(2), number(1)),
                        ctm,
                    )
                }
                emit(operator, operands)
            }

            "BT" -> {
                textMatrix = identity()
                lineMatrix = identity()
                emit(operator, operands)
            }
            "ET" -> emit(operator, operands)

            "Tf" -> {
                font = (operands.getOrNull(operands.size - 2) as? PdfNameObject)?.name?.let { fonts[it] }
                fontSize = number(1)
                emit(operator, operands)
            }
            "Tc" -> { charSpacing = number(1); emit(operator, operands) }
            "Tw" -> { wordSpacing = number(1); emit(operator, operands) }
            "Tz" -> { horizontalScale = number(1) / 100f; emit(operator, operands) }
            "TL" -> { leading = number(1); emit(operator, operands) }
            "Ts" -> { rise = number(1); emit(operator, operands) }
            "Td" -> { newLine(number(2), number(1)); emit(operator, operands) }
            "TD" -> { leading = -number(1); newLine(number(2), number(1)); emit(operator, operands) }
            "T*" -> { newLine(0f, -leading); emit(operator, operands) }
            "Tm" -> {
                if (operands.size >= 6) {
                    lineMatrix = floatArrayOf(number(6), number(5), number(4), number(3), number(2), number(1))
                    textMatrix = lineMatrix.copyOf()
                }
                emit(operator, operands)
            }

            "Tj" -> showText(operands.lastOrNull())
            "'" -> {
                newLine(0f, -leading)
                out.append("T*\n")
                showText(operands.lastOrNull())
            }
            "\"" -> {
                wordSpacing = number(3)
                charSpacing = number(2)
                out.append(pdfNumber(wordSpacing)).append(' ').append(pdfNumber(charSpacing)).append(" Tw Tc T*\n")
                newLine(0f, -leading)
                showText(operands.lastOrNull())
            }
            "TJ" -> showArray(operands.lastOrNull() as? PdfArrayObject)

            "Do" -> {
                val name = (operands.lastOrNull() as? PdfNameObject)?.name
                if (name != null && dropsImage(name)) removed++ else emit(operator, operands)
            }

            else -> emit(operator, operands)
        }
    }

    // ---- text ---------------------------------------------------------------

    /**
     * Draws a string, minus any glyph inside a removed area.
     *
     * The kept glyphs are re-emitted as their own runs, each preceded by the
     * text matrix it was drawn with, so the letters that stay do not shuffle
     * left into the space the removed ones left behind.
     */
    private fun showText(operand: PdfObject?) {
        val bytes = (operand as? PdfStringObject)?.bytes ?: return
        val encoding = font
        if (encoding == null) {
            emit("Tj", listOf(operand))
            return
        }

        val kept = StringBuilder()
        var keptStart: FloatArray? = null

        fun flush() {
            if (kept.isEmpty()) return
            out.append(matrixOf(keptStart!!)).append(" Tm <").append(kept).append("> Tj\n")
            kept.setLength(0)
            keptStart = null
        }

        val codes = encoding.codes(bytes)
        val singleByte = encoding.singleByte
        for (code in codes) {
            val before = textMatrix.copyOf()
            val width = encoding.width(code) / 1000f * fontSize + charSpacing +
                if (code == 32 && singleByte) wordSpacing else 0f
            val glyphRemoved = coversGlyph(glyphBox(width))
            advance(width * horizontalScale)

            if (glyphRemoved) {
                removed++
                flush()
            } else {
                if (kept.isEmpty()) keptStart = before
                kept.append(hex(code, singleByte))
            }
        }
        flush()
        // Whatever was kept, the pen ends where the whole string would have left it.
        out.append(matrixOf(textMatrix)).append(" Tm\n")
    }

    /** A TJ array: strings with kerning numbers between them. */
    private fun showArray(array: PdfArrayObject?) {
        if (array == null) return
        for (item in array.items) {
            when (item) {
                is PdfStringObject -> showText(item)
                is PdfNumber -> advance(-item.value.toFloat() / 1000f * fontSize * horizontalScale)
                else -> Unit
            }
        }
    }

    private fun hex(code: Int, singleByte: Boolean): String =
        if (singleByte) String.format(java.util.Locale.US, "%02X", code and 0xFF)
        else String.format(java.util.Locale.US, "%04X", code and 0xFFFF)

    /** The box one glyph occupies on the page, from the baseline up to the font size. */
    private fun glyphBox(width: Float): FloatArray {
        val start = multiply(
            floatArrayOf(fontSize * horizontalScale, 0f, 0f, fontSize, 0f, rise),
            multiply(textMatrix, ctm),
        )
        val end = multiply(
            floatArrayOf(fontSize * horizontalScale, 0f, 0f, fontSize, width * horizontalScale, rise),
            multiply(textMatrix, ctm),
        )
        val height = abs(start[3]).takeIf { it > 0.01f } ?: fontSize
        return boxOf(start[4], start[5], end[4], start[5] + height)
    }

    private fun newLine(tx: Float, ty: Float) {
        lineMatrix = multiply(floatArrayOf(1f, 0f, 0f, 1f, tx, ty), lineMatrix)
        textMatrix = lineMatrix.copyOf()
    }

    private fun advance(amount: Float) {
        textMatrix = multiply(floatArrayOf(1f, 0f, 0f, 1f, amount, 0f), textMatrix)
    }

    // ---- images and paths ---------------------------------------------------

    /** An image XObject covers the unit square, put on the page by the CTM. */
    private fun dropsImage(name: String): Boolean {
        val xObject = graph.resolve(graph.dictionary(resources?.get("XObject"))?.get(name)) as? PdfStreamObject
            ?: return false
        if (graph.name(xObject.dictionary["Subtype"]) != "Image") {
            // A form is a page within a page; its contents are out of reach here.
            missed = true
            return false
        }
        val corners = listOf(0f to 0f, 1f to 0f, 1f to 1f, 0f to 1f).map { (x, y) ->
            floatArrayOf(x * ctm[0] + y * ctm[2] + ctm[4], x * ctm[1] + y * ctm[3] + ctm[5])
        }
        val box = boxOf(
            corners.minOf { it[0] }, corners.minOf { it[1] },
            corners.maxOf { it[0] }, corners.maxOf { it[1] },
        )
        return covered(box)
    }

    private fun notePath(operator: String, operands: List<PdfObject>) {
        val numbers = operands.mapNotNull { (it as? PdfNumber)?.value?.toFloat() }
        val points = when (operator) {
            "re" -> if (numbers.size >= 4) {
                val x = numbers[numbers.size - 4]
                val y = numbers[numbers.size - 3]
                val width = numbers[numbers.size - 2]
                val height = numbers[numbers.size - 1]
                listOf(x to y, x + width to y + height)
            } else emptyList()
            "m", "l" -> if (numbers.size >= 2) listOf(numbers[numbers.size - 2] to numbers[numbers.size - 1]) else emptyList()
            "c" -> numbers.takeLast(6).chunked(2).map { it[0] to it[1] }
            "v", "y" -> numbers.takeLast(4).chunked(2).map { it[0] to it[1] }
            else -> emptyList()
        }
        for ((x, y) in points) {
            val px = x * ctm[0] + y * ctm[2] + ctm[4]
            val py = x * ctm[1] + y * ctm[3] + ctm[5]
            pathBox = pathBox?.let { boxOf(min(it[0], px), min(it[1], py), max(it[2], px), max(it[3], py)) }
                ?: boxOf(px, py, px, py)
        }
    }

    // ---- geometry -----------------------------------------------------------

    /** True when [box] lies inside any removed area, give or take a hair. */
    private fun covered(box: FloatArray): Boolean = areas.any { area ->
        box[0] >= area[0] - TOLERANCE && box[1] >= area[1] - TOLERANCE &&
            box[2] <= area[2] + TOLERANCE && box[3] <= area[3] + TOLERANCE
    }

    /**
     * A glyph goes when its middle is inside the area.
     *
     * Demanding that every corner be inside sounds safer and is not: a real
     * line of text is drawn with baselines a fraction of a point apart and the
     * odd taller glyph, so a box drawn around what the eye calls one line
     * always clips something. That left the original words sitting under the
     * replacement. Requiring the centre removes the line someone pointed at,
     * and still leaves the line above and below alone — their centres are a
     * whole line away.
     */
    private fun coversGlyph(box: FloatArray): Boolean {
        val centreX = (box[0] + box[2]) / 2f
        val centreY = (box[1] + box[3]) / 2f
        return areas.any { area ->
            centreX >= area[0] - TOLERANCE && centreX <= area[2] + TOLERANCE &&
                centreY >= area[1] - TOLERANCE && centreY <= area[3] + TOLERANCE
        }
    }

    private fun boxOf(x0: Float, y0: Float, x1: Float, y1: Float) =
        floatArrayOf(min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1))

    // ---- writing ------------------------------------------------------------

    private fun emit(operator: String, operands: List<PdfObject>) = appendTo(out, operator, operands)

    private fun appendTo(target: StringBuilder, operator: String, operands: List<PdfObject>) {
        for (operand in operands) target.append(serialize(operand)).append(' ')
        target.append(operator).append('\n')
    }

    private fun matrixOf(matrix: FloatArray) = matrix.joinToString(" ") { pdfNumber(it) }

    private fun endOfInlineImage(content: ByteArray, from: Int): Int {
        var at = from
        while (at + 1 < content.size) {
            if (content[at] == 'E'.code.toByte() && content[at + 1] == 'I'.code.toByte() &&
                (at + 2 >= content.size || isWhitespace(content[at + 2]))
            ) {
                return at + 2
            }
            at++
        }
        return content.size
    }

    private companion object {
        const val MAX_OPERANDS = 64

        /** Half a point: enough for rounding, far less than a letter. */
        const val TOLERANCE = 0.5f

        val PATH_CONSTRUCTION = setOf("m", "l", "c", "v", "y", "h", "re")
        val PATH_PAINT = setOf("S", "s", "f", "F", "f*", "B", "B*", "b", "b*", "n")
    }
}
