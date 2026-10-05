package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.SlideDeck
import app.pdfmaster.core.model.SlideShape
import app.pdfmaster.core.model.TextAlignment
import app.pdfmaster.core.model.TextRun
import java.io.OutputStream

/**
 * Writes a [SlideDeck] as a PDF, one page per slide.
 *
 * The third writer in this module, and a third deliberately. [PdfBuilder] draws
 * bitmaps and has no way to say a word, which is what keeps page numbers out of
 * an exported scan. [DocumentPdfWriter] flows paragraphs and breaks them into
 * pages wherever they fall. A slide does neither: everything on it is nailed to
 * a coordinate and nothing reflows, so a writer that lays text out would move
 * every shape off the position the deck put it at.
 *
 * Text is real text, embedded and subsetted through [PdfEmbeddedFont] exactly as
 * the document writer does — a converted deck stays searchable and selectable
 * rather than becoming a picture of itself.
 */
class SlidePdfWriter(faces: PdfFontFaces) {

    private val regular = face(faces.regular, "SR")
    private val bold = face(faces.bold, "SB") ?: regular
    private val italic = face(faces.italic, "SI") ?: regular
    private val boldItalic = face(faces.boldItalic, "SX") ?: bold

    private fun face(bytes: ByteArray?, name: String): PdfEmbeddedFont? =
        bytes?.let { raw ->
            runCatching { TrueTypeFont.parse(raw)?.let { PdfEmbeddedFont(it, name) } }.getOrNull()
        }

    /** Writes [deck] and answers how many pages it produced. */
    fun write(deck: SlideDeck, output: OutputStream, images: List<PdfImage?> = emptyList()): Int {
        requireNotNull(regular) { "This device has no usable font." }
        val slides = deck.slides.ifEmpty { listOf(app.pdfmaster.core.model.Slide()) }

        // Laid out first, so every glyph the deck uses is noted before the
        // fonts are subsetted. Encoding before that writes the original face's
        // glyph numbers into a file carrying the subsetted one.
        val pages = slides.map { slide -> layout(slide, deck) }

        val writer = PdfObjectWriter(output)
        val catalog = writer.allocate()
        val pageTree = writer.allocate()
        val pageNumbers = pages.map { writer.allocate() }
        val contentNumbers = pages.map { writer.allocate() }

        val usedFaces = listOfNotNull(regular, bold, italic, boldItalic).distinct().filter { it.isUsed }
        val fontNumbers = usedFaces.associateWith { writer.allocate() }
        val subsets = usedFaces.associateWith { it.subset() }

        val imageNumbers = pages.flatMap { page -> page.pictures.map { it.imageIndex } }
            .distinct()
            .filter { images.getOrNull(it) != null }
            .sorted()
            .associateWith { writer.allocate() }

        val width = Math.round(deck.widthPt)
        val height = Math.round(deck.heightPt)

        for ((index, page) in pages.withIndex()) {
            val fontResources = usedFaces.joinToString(" ") {
                "/${it.resourceName} ${fontNumbers.getValue(it)} 0 R"
            }
            val imageResources = page.pictures.map { it.imageIndex }.distinct()
                .mapNotNull { imageNumbers[it]?.let { number -> "/Im$it $number 0 R" } }
                .joinToString(" ")

            writer.writeObject(
                pageNumbers[index],
                "<< /Type /Page /Parent $pageTree 0 R /MediaBox [0 0 $width $height] " +
                    "/Resources << /Font << $fontResources >> " +
                    (if (imageResources.isEmpty()) "" else "/XObject << $imageResources >> ") +
                    ">> /Contents ${contentNumbers[index]} 0 R >>",
            )

            val content = buildString {
                append("0 0 0 rg\n")
                var fill = 0x000000

                // Pictures first: on a slide they are a backdrop as often as
                // they are an illustration, and text must land on top of them.
                for (picture in page.pictures) {
                    if (!imageNumbers.containsKey(picture.imageIndex)) continue
                    append("q ").append(pdfNumber(picture.width)).append(" 0 0 ")
                        .append(pdfNumber(picture.height)).append(' ').append(pdfNumber(picture.x))
                        .append(' ').append(pdfNumber(picture.y)).append(" cm /Im")
                        .append(picture.imageIndex).append(" Do Q\n")
                }

                for (drawn in page.texts) {
                    val mapping = subsets[drawn.face]?.oldToNewGlyph ?: continue
                    val colour = if (drawn.colorRgb == TextRun.NO_COLOR) 0x000000 else drawn.colorRgb
                    if (colour != fill) {
                        append(colourOf(colour))
                        fill = colour
                    }
                    append("BT /").append(drawn.face.resourceName).append(' ')
                        .append(pdfNumber(drawn.size)).append(" Tf 1 0 0 1 ")
                        .append(pdfNumber(drawn.x)).append(' ').append(pdfNumber(drawn.y))
                        .append(" Tm <").append(drawn.face.hex(drawn.text, mapping))
                        .append("> Tj ET\n")
                }
            }
            writer.writeStream(contentNumbers[index], "", content.toByteArray(Charsets.ISO_8859_1), compress = true)
        }

        writer.writeObject(
            pageTree,
            "<< /Type /Pages /Count ${pages.size} /Kids [${pageNumbers.joinToString(" ") { "$it 0 R" }}] >>",
        )
        for (face in usedFaces) face.write(writer, fontNumbers.getValue(face), subsets.getValue(face))
        for ((index, number) in imageNumbers) {
            images.getOrNull(index)?.let { writeImageXObject(writer, number, it) }
        }
        writer.writeObject(catalog, "<< /Type /Catalog /Pages $pageTree 0 R >>")
        writer.finish(catalog)

        // The face notes every glyph it was asked for and never forgets between
        // documents, so a writer is good for exactly one deck.
        return pages.size
    }

    // ---- turning a slide into things at coordinates -------------------------

    private class Page(val texts: List<Drawn>, val pictures: List<Placed>)

    private class Drawn(
        val text: String,
        val x: Float,
        val y: Float,
        val size: Float,
        val face: PdfEmbeddedFont,
        val colorRgb: Int,
    )

    private class Placed(
        val imageIndex: Int,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
    )

    private fun layout(slide: app.pdfmaster.core.model.Slide, deck: SlideDeck): Page {
        val texts = mutableListOf<Drawn>()
        val pictures = mutableListOf<Placed>()

        for (shape in slide.shapes) {
            when (shape) {
                is SlideShape.Picture -> pictures += Placed(
                    imageIndex = shape.imageIndex,
                    x = shape.rect.leftPt,
                    // PDF counts up from the bottom; a slide counts down from
                    // the top, so every y is flipped once, here.
                    y = deck.heightPt - shape.rect.bottomPt,
                    width = shape.rect.widthPt.coerceAtLeast(1f),
                    height = shape.rect.heightPt.coerceAtLeast(1f),
                )
                is SlideShape.TextBox -> texts += layoutText(shape, deck)
            }
        }
        return Page(texts, pictures)
    }

    private fun layoutText(box: SlideShape.TextBox, deck: SlideDeck): List<Drawn> {
        if (box.isBlank) return emptyList()
        val size = (if (box.sizePt > 0f) box.sizePt else DEFAULT_SIZE_PT).coerceIn(MIN_SIZE_PT, MAX_SIZE_PT)
        val indent = box.indent * INDENT_PER_LEVEL_PT
        val marker = if (box.bulleted) BULLET else ""
        val markerWidth = if (marker.isEmpty()) 0f else measure(marker, regular!!, size) + size * 0.35f

        val left = box.rect.leftPt + indent
        val available = (box.rect.widthPt - indent - markerWidth).coerceAtLeast(size)
        val lines = wrap(box.runs, size, available)

        val drawn = mutableListOf<Drawn>()
        // The first baseline sits one ascent below the top of the box, which is
        // where PowerPoint puts it and where the reader expects to find it.
        var baseline = deck.heightPt - box.rect.topPt - size * ASCENT
        for ((index, line) in lines.withIndex()) {
            if (baseline < -size) break
            val lineWidth = line.sumOf { measure(it.text, it.face, size).toDouble() }.toFloat()
            var x = when (box.alignment) {
                TextAlignment.CENTER -> left + markerWidth + (available - lineWidth) / 2f
                TextAlignment.END -> left + markerWidth + (available - lineWidth)
                TextAlignment.START -> left + markerWidth
            }.coerceAtLeast(left)

            if (index == 0 && marker.isNotEmpty()) {
                regular!!.note(marker)
                drawn += Drawn(marker, left, baseline, size, regular, box.runs.first().colorRgb)
            }
            for (piece in line) {
                piece.face.note(piece.text)
                drawn += Drawn(piece.text, x, baseline, size, piece.face, piece.colorRgb)
                x += measure(piece.text, piece.face, size)
            }
            baseline -= size * LINE_SPACING
        }
        return drawn
    }

    private class Piece(val text: String, val face: PdfEmbeddedFont, val colorRgb: Int)

    /**
     * Breaks the runs into lines that fit [available].
     *
     * A slide's box is a fixed rectangle, so text that does not fit has to wrap
     * inside it rather than run off the edge — which is what PowerPoint does and
     * what the reader is expecting to see.
     */
    private fun wrap(runs: List<TextRun>, size: Float, available: Float): List<List<Piece>> {
        val lines = mutableListOf<MutableList<Piece>>()
        var line = mutableListOf<Piece>()
        var width = 0f

        for (run in runs) {
            val face = faceFor(run.bold, run.italic)
            for (word in run.text.split(WORDS).filter { it.isNotEmpty() }) {
                val wordWidth = measure(word, face, size)
                // A word wider than the whole box goes on its own line rather
                // than forcing an empty one in front of it.
                if (width > 0f && width + wordWidth > available) {
                    lines += line
                    line = mutableListOf()
                    width = 0f
                    if (word.isBlank()) continue
                }
                line += Piece(word, face, run.colorRgb)
                width += wordWidth
            }
        }
        if (line.isNotEmpty()) lines += line
        // The space that ended a line is not wanted at the start of the next
        // one, and on a centred or right-aligned line it shifts the whole line.
        return lines.map { pieces ->
            pieces.mapIndexed { index, piece ->
                if (index == pieces.lastIndex) Piece(piece.text.trimEnd(), piece.face, piece.colorRgb)
                else piece
            }.filter { it.text.isNotEmpty() }
        }.filter { it.isNotEmpty() }
    }

    private fun faceFor(wantBold: Boolean, wantItalic: Boolean): PdfEmbeddedFont = when {
        wantBold && wantItalic -> boldItalic!!
        wantBold -> bold!!
        wantItalic -> italic!!
        else -> regular!!
    }

    private fun measure(text: String, face: PdfEmbeddedFont, size: Float): Float {
        var width = 0
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            width += face.font.advanceWidth(face.glyph(codePoint))
            index += Character.charCount(codePoint)
        }
        return width * size / 1000f
    }

    private fun colourOf(rgb: Int): String {
        val r = ((rgb shr 16) and 0xFF) / 255f
        val g = ((rgb shr 8) and 0xFF) / 255f
        val b = (rgb and 0xFF) / 255f
        return "${pdfNumber(r)} ${pdfNumber(g)} ${pdfNumber(b)} rg\n"
    }

    private companion object {
        const val DEFAULT_SIZE_PT = 18f
        const val MIN_SIZE_PT = 4f
        const val MAX_SIZE_PT = 400f
        const val LINE_SPACING = 1.2f

        /** Where the first baseline sits below the top of a box. */
        const val ASCENT = 0.85f
        const val INDENT_PER_LEVEL_PT = 24f
        const val BULLET = "•"

        /** Split on spaces but keep them, so wrapping does not eat the gaps. */
        val WORDS = Regex("(?<= )")
    }
}
