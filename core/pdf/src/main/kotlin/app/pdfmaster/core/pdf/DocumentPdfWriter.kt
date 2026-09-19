package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.DocBlock
import app.pdfmaster.core.model.ParagraphStyle
import app.pdfmaster.core.model.RichDocument
import app.pdfmaster.core.model.TextAlignment
import app.pdfmaster.core.model.TextRun
import java.io.OutputStream

/** The four TrueType faces a document is set in. Only [regular] is required. */
class PdfFontFaces(
    val regular: ByteArray,
    val bold: ByteArray? = null,
    val italic: ByteArray? = null,
    val boldItalic: ByteArray? = null,
)

/**
 * Lays a [RichDocument] out onto pages and writes it as a PDF whose text is
 * really text — selectable, searchable, and a few kilobytes rather than a few
 * megabytes.
 *
 * The alternative was to draw the document to a bitmap and reuse the scan
 * exporter. That would have been a fraction of this code and it would have been
 * the wrong answer: a converted Word file that cannot be searched or copied out
 * of is a picture of a document, and it would have arrived at roughly thirty
 * times the size, undoing the compression work the rest of this app is built on.
 *
 * Fonts are embedded, subsetted to the glyphs the document actually uses, and
 * given a ToUnicode map so that copy-and-paste returns the original characters
 * rather than glyph numbers. Nothing is downloaded: the faces are handed in by
 * the caller, which reads them off the device.
 */
class DocumentPdfWriter(faces: PdfFontFaces) {

    private val regular = Face(requireNotNull(TrueTypeFont.parse(faces.regular)) { "unreadable font" }, "F1")
    private val bold = face(faces.bold, "F2") ?: regular
    private val italic = face(faces.italic, "F3") ?: regular
    private val boldItalic = face(faces.boldItalic, "F4") ?: bold

    private fun face(bytes: ByteArray?, name: String): Face? =
        bytes?.let { TrueTypeFont.parse(it) }?.let { Face(it, name) }

    /**
     * The sheet being written, taken from the document rather than assumed.
     *
     * A résumé set on US Letter is 612 × 792 and a report from a European office
     * is 595 × 842; forcing either onto the other moves every line break on
     * every page. The reader reports what the source used and it is honoured
     * here, with A4 as the fallback for a source that never said.
     */
    private var pageWidth = A4_WIDTH
    private var pageHeight = A4_HEIGHT
    private var marginLeft = DEFAULT_MARGIN
    private var marginRight = DEFAULT_MARGIN
    private var marginTop = DEFAULT_MARGIN
    private var marginBottom = DEFAULT_MARGIN

    private val contentWidth: Float
        get() = (pageWidth - marginLeft - marginRight).coerceAtLeast(MIN_COLUMN * 2)

    /** Writes [document] and returns the number of pages it came to. */
    fun write(document: RichDocument, output: OutputStream): Int {
        adoptPage(document)
        val pages = layout(document)
        emit(pages, document, output)
        return pages.size
    }

    private fun adoptPage(document: RichDocument) {
        val page = document.page
        pageWidth = page.widthPt.coerceIn(MIN_PAGE_POINTS, MAX_PAGE_POINTS)
        pageHeight = page.heightPt.coerceIn(MIN_PAGE_POINTS, MAX_PAGE_POINTS)
        // A margin wide enough to leave no column is a misread file, not a layout.
        val widest = pageWidth / 2f - MIN_COLUMN
        val tallest = pageHeight / 2f - MIN_COLUMN
        marginLeft = page.marginLeftPt.coerceIn(0f, widest)
        marginRight = page.marginRightPt.coerceIn(0f, widest)
        marginTop = page.marginTopPt.coerceIn(0f, tallest)
        marginBottom = page.marginBottomPt.coerceIn(0f, tallest)
    }

    // ---- layout -------------------------------------------------------------

    private fun layout(document: RichDocument): List<Page> {
        val pages = mutableListOf<Page>()
        var page = Page()
        var y = pageHeight - marginTop

        fun newPage() {
            pages += page
            page = Page()
            y = pageHeight - marginTop
        }

        fun ensureRoom(needed: Float) {
            if (y - needed < marginBottom) newPage()
        }

        for (block in document.blocks) {
            when (block) {
                DocBlock.PageBreak -> if (!page.isEmpty) newPage()

                is DocBlock.Rule -> {
                    val thickness = block.thicknessPt.coerceIn(0.4f, 4f)
                    ensureRoom(thickness + RULE_SPACING * 2)
                    y -= RULE_SPACING
                    page.rules += Rule(
                        marginLeft,
                        y,
                        contentWidth * block.widthFraction.coerceIn(0.1f, 1f),
                        thickness,
                        block.colorRgb,
                    )
                    y -= thickness + RULE_SPACING
                }

                is DocBlock.Text -> {
                    val metrics = metricsFor(block.style)
                    // Spacing the source measured wins over the style's default:
                    // it is what the document actually looked like.
                    y -= if (block.spaceBeforePt > 0f) block.spaceBeforePt else metrics.spaceBefore
                    if (block.isBlank) {
                        y -= metrics.lineHeight * 0.6f
                        continue
                    }

                    // The text's indent, with the marker hanging to the left of
                    // it, which is what a hanging indent is.
                    val indent = block.indentWidth()
                    val marker = block.marker()
                    val available = contentWidth - indent
                    val lines = wrap(block.runs, metrics, available)
                    val left = marginLeft + indent
                    val markerX = (left - marker.width).coerceAtLeast(marginLeft)

                    lines.forEachIndexed { index, line ->
                        ensureRoom(metrics.lineHeight)
                        y -= metrics.lineHeight
                        if (index == 0 && marker.text.isNotEmpty()) {
                            page.draw(marker.text, regular, metrics.size, markerX, y)
                        }
                        // Centring and right alignment are measured, not faked
                        // with spaces, so they hold whatever the type does.
                        val slack = (available - lineWidth(line, metrics)).coerceAtLeast(0f)
                        val x = when (block.alignment) {
                            TextAlignment.CENTER -> left + slack / 2f
                            TextAlignment.END -> left + slack
                            TextAlignment.START -> left
                        }
                        page.drawLine(
                            pieces = line,
                            startX = x,
                            y = y,
                            metrics = metrics,
                            // A right tab stop at the edge of the measure, which
                            // is what holds a job's dates against the margin.
                            rightEdge = if (block.hasRightTab) marginLeft + contentWidth else null,
                        )
                    }
                    y -= if (block.spaceAfterPt > 0f) block.spaceAfterPt else metrics.spaceAfter
                }

                is DocBlock.Picture -> {
                    val image = document.images.getOrNull(block.imageIndex) ?: continue
                    if (!image.mimeType.isJpeg()) continue
                    val ratio = if (image.widthPx > 0 && image.heightPx > 0) {
                        image.heightPx.toFloat() / image.widthPx
                    } else {
                        pageHeight / pageWidth
                    }
                    var width = contentWidth
                    var height = width * ratio
                    val maxHeight = pageHeight - marginTop - marginBottom
                    if (height > maxHeight) {
                        height = maxHeight
                        width = height / ratio
                    }
                    ensureRoom(height)
                    y -= height
                    page.images += PlacedImage(block.imageIndex, marginLeft, y, width, height)
                    y -= IMAGE_SPACING
                }

                is DocBlock.Table -> {
                    val columns = block.columnCount
                    if (columns == 0) continue
                    val metrics = metricsFor(ParagraphStyle.BODY)
                    val columnWidth = contentWidth / columns

                    y -= metrics.spaceBefore
                    for (row in block.rows) {
                        val cellLines = (0 until columns).map { column ->
                            wrap(row.getOrNull(column).orEmpty(), metrics, columnWidth - 2 * CELL_PADDING)
                        }
                        val rowHeight = (cellLines.maxOfOrNull { it.size } ?: 1)
                            .coerceAtLeast(1) * metrics.lineHeight + 2 * CELL_PADDING
                        ensureRoom(rowHeight)

                        val top = y
                        y -= rowHeight
                        cellLines.forEachIndexed { column, lines ->
                            var lineY = top - CELL_PADDING
                            for (line in lines) {
                                lineY -= metrics.lineHeight
                                page.drawLine(
                                    line,
                                    marginLeft + column * columnWidth + CELL_PADDING,
                                    lineY + metrics.lineHeight * 0.25f,
                                    metrics,
                                )
                            }
                        }
                        page.rules += Rule(marginLeft, y, contentWidth, HAIRLINE)
                        for (column in 0..columns) {
                            page.rules += Rule(
                                marginLeft + column * columnWidth, y, HAIRLINE, rowHeight,
                            )
                        }
                        page.rules += Rule(marginLeft, top, contentWidth, HAIRLINE)
                    }
                    y -= metrics.spaceAfter
                }
            }
        }

        pages += page
        return pages.ifEmpty { listOf(Page()) }
    }

    /**
     * How far in the paragraph's text starts.
     *
     * A measured indent wins: it is where the source actually put the text, and
     * a list level is only a guess at it. The level is the fallback for a
     * document that arrived without measurements.
     */
    private fun DocBlock.Text.indentWidth(): Float = when {
        indentPt > 0f -> indentPt
        style.isList -> (indent + 1) * LIST_INDENT
        style == ParagraphStyle.QUOTE -> QUOTE_INDENT
        else -> 0f
    }

    /**
     * The marker to draw, and how much room it takes.
     *
     * The source's own marker is used when it recorded one, at the width it
     * recorded — that is what puts an "o" sub-bullet back as an "o" and keeps a
     * hand-numbered list numbered the way its author numbered it.
     */
    private fun DocBlock.Text.marker(): Marker {
        if (marker.isNotEmpty()) {
            val measured = if (hangingIndentPt > 0f) hangingIndentPt else null
            return Marker(marker, measured ?: measure("$marker  ", regular, BODY_SIZE))
        }
        return when (style) {
            ParagraphStyle.BULLET -> Marker("•  ", measure("•  ", regular, BODY_SIZE))
            ParagraphStyle.NUMBERED -> {
                val text = "${if (number > 0) number else 1}.  "
                Marker(text, measure(text, regular, BODY_SIZE))
            }
            else -> Marker("", 0f)
        }
    }

    private class Marker(val text: String, val width: Float)

    /**
     * Greedy word wrap across runs, so a line can change weight mid-way and
     * still break in the right place. Words are measured, not counted: a
     * proportional face makes "illicit" and "WWWWWWW" the same number of
     * characters and nothing like the same width.
     */
    private fun wrap(runs: List<TextRun>, metrics: Metrics, available: Float): List<List<Piece>> {
        val width = available.coerceAtLeast(MIN_COLUMN)
        val lines = mutableListOf<List<Piece>>()
        var current = mutableListOf<Piece>()
        var used = 0f

        fun endLine() {
            while (current.isNotEmpty() && current.last().text.isBlank()) current.removeAt(current.size - 1)
            if (current.isNotEmpty()) lines += current
            current = mutableListOf()
            used = 0f
        }

        for (run in runs) {
            val face = faceFor(run.bold || metrics.bold, run.italic || metrics.italic)
            for (segment in run.text.split('\n').withIndex()) {
                if (segment.index > 0) endLine()
                for (token in segment.value.tokenize()) {
                    val runSize = if (run.sizePt > 0f) run.sizePt else metrics.size
                    val pieceWidth = measure(token, face, runSize)
                    val blank = token.isBlank()
                    if (!blank && used > 0f && used + pieceWidth > width) endLine()
                    if (blank && used == 0f) continue

                    val size = if (run.sizePt > 0f) run.sizePt else metrics.size
                    if (pieceWidth > width && !blank) {
                        // A single unbreakable token longer than the column —
                        // a URL, usually. Split it rather than let it run off.
                        for (character in token) {
                            val characterWidth = measure(character.toString(), face, runSize)
                            if (used + characterWidth > width && used > 0f) endLine()
                            current += Piece(
                                character.toString(), face, run.underline, size, run.colorRgb,
                            )
                            used += characterWidth
                        }
                    } else {
                        current += Piece(token, face, run.underline, size, run.colorRgb)
                        used += pieceWidth
                    }
                }
            }
        }
        endLine()
        return lines.ifEmpty { listOf(emptyList()) }
    }

    /** Words and the runs of spaces between them, both kept. */
    private fun String.tokenize(): List<String> {
        val out = mutableListOf<String>()
        var index = 0
        while (index < length) {
            val blank = this[index].isWhitespace()
            var end = index
            while (end < length && this[end].isWhitespace() == blank) end++
            out += substring(index, end)
            index = end
        }
        return out
    }

    /** How wide a laid-out line is, which alignment and tab stops both need. */
    private fun lineWidth(pieces: List<Piece>, metrics: Metrics): Float = pieces.sumOf { piece ->
        val size = if (piece.sizePt > 0f) piece.sizePt else metrics.size
        measure(piece.text, piece.face, size).toDouble()
    }.toFloat()

    private fun measure(text: String, face: Face, size: Float): Float {
        var width = 0
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            width += face.font.advanceWidth(face.glyph(codePoint))
            index += Character.charCount(codePoint)
        }
        return width * size / 1000f
    }

    private fun faceFor(wantBold: Boolean, wantItalic: Boolean): Face = when {
        wantBold && wantItalic -> boldItalic
        wantBold -> bold
        wantItalic -> italic
        else -> regular
    }

    private fun metricsFor(style: ParagraphStyle): Metrics = when (style) {
        ParagraphStyle.TITLE -> Metrics(23f, bold = true, spaceBefore = 0f, spaceAfter = 12f)
        ParagraphStyle.HEADING_1 -> Metrics(17f, bold = true, spaceBefore = 16f, spaceAfter = 6f)
        ParagraphStyle.HEADING_2 -> Metrics(14f, bold = true, spaceBefore = 13f, spaceAfter = 5f)
        ParagraphStyle.HEADING_3 -> Metrics(12f, bold = true, spaceBefore = 11f, spaceAfter = 4f)
        ParagraphStyle.QUOTE -> Metrics(BODY_SIZE, italic = true, spaceBefore = 6f, spaceAfter = 6f)
        ParagraphStyle.BULLET, ParagraphStyle.NUMBERED ->
            Metrics(BODY_SIZE, spaceBefore = 0f, spaceAfter = 3f)
        ParagraphStyle.BODY -> Metrics(BODY_SIZE, spaceBefore = 0f, spaceAfter = 8f)
    }

    private class Metrics(
        val size: Float,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val spaceBefore: Float,
        val spaceAfter: Float,
    ) {
        val lineHeight: Float get() = size * LINE_SPACING
    }

    private class Piece(
        val text: String,
        val face: Face,
        val underline: Boolean,
        val sizePt: Float,
        val colorRgb: Int,
    )

    // ---- the page under construction ---------------------------------------

    private inner class Page {
        val texts = mutableListOf<DrawnText>()
        val images = mutableListOf<PlacedImage>()
        val rules = mutableListOf<Rule>()

        val isEmpty: Boolean get() = texts.isEmpty() && images.isEmpty() && rules.isEmpty()

        /**
         * Records the text rather than encoding it. Which glyph number to write
         * is not known yet: the fonts are subsetted once the whole document has
         * been laid out, and subsetting renumbers the glyphs. Encoding here
         * would write the numbers of the original face into a file that carries
         * the subsetted one, and every character would come out as a different
         * one — which is exactly the bug this shape prevents.
         */
        fun draw(
            text: String,
            face: Face,
            size: Float,
            x: Float,
            y: Float,
            colorRgb: Int = app.pdfmaster.core.model.TextRun.NO_COLOR,
        ) {
            if (text.isEmpty()) return
            face.note(text)
            texts += DrawnText(text, face, size, x, y, colorRgb)
        }

        /**
         * One line of pieces, left to right.
         *
         * [rightEdge] turns a tab into a real right tab stop: everything after
         * the tab is measured and placed so that it *ends* at that edge. A tab
         * has no width of its own, so without this it collapses to nothing and a
         * job title and its dates end up jammed together — which is what "the
         * layout fell apart" looks like in a converted résumé.
         */
        fun drawLine(
            pieces: List<Piece>,
            startX: Float,
            y: Float,
            metrics: Metrics,
            rightEdge: Float? = null,
        ) {
            var x = startX
            val tabAt = if (rightEdge == null) -1 else pieces.indexOfFirst { it.text.contains('\t') }

            for ((index, piece) in pieces.withIndex()) {
                val size = if (piece.sizePt > 0f) piece.sizePt else metrics.size
                val width = measure(piece.text, piece.face, size)

                if (index == tabAt && rightEdge != null) {
                    val trailing = pieces.drop(index + 1)
                    val needed = lineWidth(trailing, metrics)
                    // Never move text backwards: an over-long line keeps a single
                    // space rather than overlapping what came before it.
                    x = maxOf(x + measure(" ", piece.face, size), rightEdge - needed)
                    continue
                }

                if (piece.text.isNotBlank()) {
                    draw(piece.text, piece.face, size, x, y, piece.colorRgb)
                    if (piece.underline) {
                        rules += Rule(x, y - size * 0.12f, width, size * 0.055f, piece.colorRgb)
                    }
                }
                x += width
            }
        }
    }

    private class DrawnText(
        val text: String,
        val face: Face,
        val size: Float,
        val x: Float,
        val y: Float,
        val colorRgb: Int,
    )

    private class PlacedImage(val index: Int, val x: Float, val y: Float, val width: Float, val height: Float)
    private class Rule(
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val colorRgb: Int = app.pdfmaster.core.model.TextRun.NO_COLOR,
    )

    /** One embedded face, and the glyphs this document has asked it for. */
    private class Face(val font: TrueTypeFont, val resourceName: String) {
        val usedGlyphs = sortedSetOf(0)
        private val unicodeByGlyph = HashMap<Int, Int>()

        fun glyph(codePoint: Int): Int = font.glyphFor(codePoint)

        /** Remembers which glyphs this face has been asked to draw. */
        fun note(text: String) {
            var index = 0
            while (index < text.length) {
                val codePoint = text.codePointAt(index)
                val glyph = font.glyphFor(codePoint)
                usedGlyphs += glyph
                unicodeByGlyph[glyph] = codePoint
                index += Character.charCount(codePoint)
            }
        }

        /** The text as glyph numbers in the subsetted font's numbering. */
        fun hex(text: String, oldToNew: Map<Int, Int>): String = buildString {
            var index = 0
            while (index < text.length) {
                val codePoint = text.codePointAt(index)
                val glyph = font.glyphFor(codePoint)
                append(String.format(java.util.Locale.US, "%04X", oldToNew[glyph] ?: 0))
                index += Character.charCount(codePoint)
            }
        }

        fun unicodeFor(glyph: Int): Int? = unicodeByGlyph[glyph]
    }

    // ---- emitting -----------------------------------------------------------

    private fun emit(pages: List<Page>, document: RichDocument, output: OutputStream) {
        val writer = PdfObjectWriter(output)

        val catalog = writer.allocate()
        val pageTree = writer.allocate()
        val pageNumbers = pages.map { writer.allocate() }
        val contentNumbers = pages.map { writer.allocate() }

        val usedFaces = listOf(regular, bold, italic, boldItalic).distinct()
            .filter { it.usedGlyphs.size > 1 }
        val fontNumbers = usedFaces.associateWith { writer.allocate() }

        // Subset first: the page content is written in the subsetted numbering,
        // so it cannot be produced until this exists.
        val subsets = usedFaces.associateWith { it.font.subset(it.usedGlyphs) }

        // Only images that are actually on a page, and only JPEG: a PNG's bytes
        // are not raw samples and cannot be handed to a PDF image XObject, so the
        // caller transcodes before it gets here. Numbers are allocated for these
        // alone, because an allocated object that never gets written is a broken file.
        val imageNumbers = pages.flatMap { it.images }.map { it.index }.distinct()
            .filter { document.images.getOrNull(it)?.mimeType?.isJpeg() == true }
            .sorted()
            .associateWith { writer.allocate() }

        // Pages.
        for ((index, page) in pages.withIndex()) {
            val fontResources = usedFaces.joinToString(" ") {
                "/${it.resourceName} ${fontNumbers.getValue(it)} 0 R"
            }
            val imageResources = page.images.map { it.index }.distinct()
                .mapNotNull { imageNumbers[it]?.let { number -> "/Im$it $number 0 R" } }
                .joinToString(" ")

            writer.writeObject(
                pageNumbers[index],
                "<< /Type /Page /Parent $pageTree 0 R " +
                    "/MediaBox [0 0 ${Math.round(pageWidth)} ${Math.round(pageHeight)}] " +
                    "/Resources << /Font << $fontResources >> " +
                    (if (imageResources.isEmpty()) "" else "/XObject << $imageResources >> ") +
                    ">> /Contents ${contentNumbers[index]} 0 R >>",
            )

            val content = buildString {
                append("0 0 0 rg\n0 0 0 RG\n")
                var fill = 0x000000
                for (rule in page.rules) {
                    val colour = if (rule.colorRgb == app.pdfmaster.core.model.TextRun.NO_COLOR) {
                        0x000000
                    } else {
                        rule.colorRgb
                    }
                    if (colour != fill) { append(fillColour(colour)); fill = colour }
                    append(pdfNumber(rule.x)).append(' ').append(pdfNumber(rule.y)).append(' ')
                        .append(pdfNumber(rule.width)).append(' ').append(pdfNumber(rule.height))
                        .append(" re f\n")
                }
                for (image in page.images) {
                    if (!imageNumbers.containsKey(image.index)) continue
                    append("q ").append(pdfNumber(image.width)).append(" 0 0 ")
                        .append(pdfNumber(image.height)).append(' ').append(pdfNumber(image.x))
                        .append(' ').append(pdfNumber(image.y)).append(" cm /Im")
                        .append(image.index).append(" Do Q\n")
                }
                for (drawn in page.texts) {
                    val mapping = subsets[drawn.face]?.oldToNewGlyph ?: continue
                    val colour = if (drawn.colorRgb == app.pdfmaster.core.model.TextRun.NO_COLOR) {
                        0x000000
                    } else {
                        drawn.colorRgb
                    }
                    if (colour != fill) { append(fillColour(colour)); fill = colour }
                    append("BT /").append(drawn.face.resourceName).append(' ')
                        .append(pdfNumber(drawn.size)).append(" Tf 1 0 0 1 ")
                        .append(pdfNumber(drawn.x)).append(' ').append(pdfNumber(drawn.y))
                        .append(" Tm <").append(drawn.face.hex(drawn.text, mapping))
                        .append("> Tj ET\n")
                }
            }
            writer.writeStream(
                contentNumbers[index],
                "",
                content.toByteArray(Charsets.ISO_8859_1),
                compress = true,
            )
        }

        writer.writeObject(
            pageTree,
            "<< /Type /Pages /Count ${pages.size} " +
                "/Kids [${pageNumbers.joinToString(" ") { "$it 0 R" }}] >>",
        )

        for ((face, number) in fontNumbers) writeFont(writer, face, number, subsets.getValue(face))

        for ((index, number) in imageNumbers) {
            val image = document.images[index]
                writeImage(writer, number, image.bytes, image.mimeType, image.widthPx, image.heightPx)
        }

        writer.writeObject(catalog, "<< /Type /Catalog /Pages $pageTree 0 R >>")
        writer.finish(catalog)
    }

    /**
     * A composite (Type0) font with Identity-H encoding: the text is glyph
     * numbers, which sidesteps every legacy single-byte encoding and lets one
     * font serve any script the face covers. The ToUnicode map is what keeps the
     * text copyable — without it a reader can show the document perfectly and
     * still yield nonsense when you select it.
     */
    private fun writeFont(
        writer: PdfObjectWriter,
        face: Face,
        number: Int,
        subset: TrueTypeFont.Subset,
    ) {
        val descendant = writer.allocate()
        val descriptor = writer.allocate()
        val fontFile = writer.allocate()
        val toUnicode = writer.allocate()

        val tag = subsetTag(face.resourceName)
        val name = "$tag+PdfMasterText"

        writer.writeObject(
            number,
            "<< /Type /Font /Subtype /Type0 /BaseFont /${pdfName(name)} /Encoding /Identity-H " +
                "/DescendantFonts [$descendant 0 R] /ToUnicode $toUnicode 0 R >>",
        )

        val widths = subset.oldToNewGlyph.entries
            .filter { it.value != 0 }
            .sortedBy { it.value }
            .joinToString(" ") { "${it.value} [${face.font.advanceWidth(it.key)}]" }

        writer.writeObject(
            descendant,
            "<< /Type /Font /Subtype /CIDFontType2 /BaseFont /${pdfName(name)} " +
                "/CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> " +
                "/FontDescriptor $descriptor 0 R /DW 1000 /W [$widths] /CIDToGIDMap /Identity >>",
        )

        val flags = (if (face.font.isFixedPitch) 1 else 0) or 4 or
            (if (face.font.italicAngle != 0) 64 else 32)
        writer.writeObject(
            descriptor,
            "<< /Type /FontDescriptor /FontName /${pdfName(name)} /Flags $flags " +
                "/FontBBox [${face.font.bounds.joinToString(" ")}] " +
                "/ItalicAngle ${face.font.italicAngle} /Ascent ${face.font.ascender} " +
                "/Descent ${face.font.descender} /CapHeight ${face.font.capHeight} " +
                "/StemV 80 /FontFile2 $fontFile 0 R >>",
        )

        writer.writeStream(
            fontFile,
            "/Length1 ${subset.bytes.size}",
            subset.bytes,
            compress = true,
        )

        writer.writeStream(
            toUnicode,
            "",
            toUnicodeCMap(face, subset).toByteArray(Charsets.ISO_8859_1),
            compress = true,
        )
    }

    private fun toUnicodeCMap(face: Face, subset: TrueTypeFont.Subset): String {
        val mappings = subset.oldToNewGlyph.entries
            .mapNotNull { (old, new) -> face.unicodeFor(old)?.let { new to it } }
            .filter { it.first != 0 }
            .sortedBy { it.first }

        return buildString {
            append("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n")
            append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n")
            append("/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n")
            append("1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n")
            // The format allows at most 100 entries per block.
            for (chunk in mappings.chunked(100)) {
                append("${chunk.size} beginbfchar\n")
                for ((cid, codePoint) in chunk) {
                    append(String.format(java.util.Locale.US, "<%04X> <", cid))
                    if (Character.charCount(codePoint) == 2) {
                        val chars = Character.toChars(codePoint)
                        append(String.format(java.util.Locale.US, "%04X%04X", chars[0].code, chars[1].code))
                    } else {
                        append(String.format(java.util.Locale.US, "%04X", codePoint))
                    }
                    append(">\n")
                }
                append("endbfchar\n")
            }
            append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n")
        }
    }

    private fun writeImage(
        writer: PdfObjectWriter,
        number: Int,
        bytes: ByteArray,
        mimeType: String,
        widthPx: Int,
        heightPx: Int,
    ) {
        // A JPEG goes in as it is — DCTDecode is a PDF filter, so the bytes are
        // already in a form the reader understands. Anything else is re-encoded
        // by the caller before it gets here.
        val size = if (widthPx > 0 && heightPx > 0) widthPx to heightPx else jpegSize(bytes)
        writer.writeStream(
            number,
            "/Type /XObject /Subtype /Image /Width ${size.first} /Height ${size.second} " +
                "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode",
            bytes,
            compress = false,
        )
    }

    /** Reads a JPEG's dimensions out of its SOF marker, for images we were not told about. */
    private fun jpegSize(bytes: ByteArray): Pair<Int, Int> {
        var at = 2
        while (at + 9 < bytes.size) {
            if ((bytes[at].toInt() and 0xFF) != 0xFF) { at++; continue }
            val marker = bytes[at + 1].toInt() and 0xFF
            val length = ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                val height = ((bytes[at + 5].toInt() and 0xFF) shl 8) or (bytes[at + 6].toInt() and 0xFF)
                val width = ((bytes[at + 7].toInt() and 0xFF) shl 8) or (bytes[at + 8].toInt() and 0xFF)
                return width to height
            }
            at += 2 + length
        }
        return 1 to 1
    }

    /** `r g b rg` with the channels as PDF reals in 0..1. */
    private fun fillColour(rgb: Int): String {
        fun channel(shift: Int) = pdfNumber(((rgb shr shift) and 0xFF) / 255f)
        return "${channel(16)} ${channel(8)} ${channel(0)} rg\n"
    }

    private fun subsetTag(seed: String): String {
        // Six uppercase letters, required to be unique per subset in a file.
        val letters = StringBuilder()
        var value = seed.hashCode().toLong() and 0xFFFFFF
        repeat(6) {
            letters.append('A' + (value % 26).toInt())
            value /= 26
        }
        return letters.toString()
    }

    private companion object {
        /** Only a fallback now: the document's own sheet is used when it has one. */
        const val A4_WIDTH = 595f
        const val A4_HEIGHT = 842f
        const val DEFAULT_MARGIN = 56f

        /** Wide enough for a line of type, small enough to be a real sheet. */
        const val MIN_PAGE_POINTS = 144f
        const val MAX_PAGE_POINTS = 5000f
        const val BODY_SIZE = 11f
        const val LINE_SPACING = 1.32f
        const val LIST_INDENT = 18f
        const val QUOTE_INDENT = 24f
        const val CELL_PADDING = 4f
        const val HAIRLINE = 0.6f
        const val IMAGE_SPACING = 10f
        const val MIN_COLUMN = 24f
        const val RULE_SPACING = 4f
    }
}

/** DCTDecode is a PDF filter, so a JPEG is the one image that needs no re-encoding. */
internal fun String.isJpeg(): Boolean = equals("image/jpeg", true) || equals("image/jpg", true)
