package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.EditFont
import app.pdfmaster.core.model.EditRect
import app.pdfmaster.core.model.EraseEdit
import app.pdfmaster.core.model.ImageEdit
import app.pdfmaster.core.model.InkEdit
import app.pdfmaster.core.model.PageEdit
import app.pdfmaster.core.model.ShapeEdit
import app.pdfmaster.core.model.ShapeKind
import app.pdfmaster.core.model.TextEdit
import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Draws added text, pictures, shapes and freehand strokes onto the pages of an
 * existing PDF.
 *
 * The original file is never re-rendered: its objects are copied through
 * untouched and the edits arrive as one extra content stream per page, so a
 * text PDF stays selectable and searchable, a scan keeps its image, and the
 * file grows by about what was added and nothing more.
 *
 * Added text is real text in an embedded, subsetted face — the same machinery
 * the Word converter uses — so it can be selected, searched and copied too.
 *
 * Coordinates arrive as points from the top-left of the page as displayed.
 * The MediaBox origin and /Rotate are resolved once, in [pageMatrix], and
 * never leak into the model or the UI.
 */
class PdfEditor(private val faces: PdfFontFaces) {

    /**
     * Applies [edits] to [source] and returns the new file. [imageBytes]
     * supplies the picture behind an [ImageEdit] — this class reads no files
     * itself. Pages with no edits are left exactly as they were.
     */
    fun apply(
        source: ByteArray,
        edits: List<PageEdit>,
        imageBytes: (ImageEdit) -> PdfImage? = { null },
    ): ByteArray {
        if (edits.isEmpty()) return source

        val graph = PdfObjectGraph.parse(source)
        val pageNumbers = graph.pageReferences()
        val rewriter = PdfFileRewriter(graph)
        val fonts = Fonts(faces)
        val images = HashMap<String, Int>()
        val drawnPages = mutableListOf<DrawnPage>()

        // First pass: draw every page, noting which glyphs each face is asked
        // for. The text cannot be encoded yet — subsetting renumbers glyphs,
        // so a run encoded now would name glyphs of the unsubsetted face.
        for ((pageIndex, pageEdits) in edits.groupBy { it.pageIndex }.toSortedMap()) {
            val pageNumber = pageNumbers.getOrNull(pageIndex) ?: continue
            val page = graph.dictionary(graph.object_(pageNumber)) ?: continue
            val inherited = inheritedPage(graph, page)

            val content = mutableListOf<Chunk>()
            val usedFonts = LinkedHashSet<PdfEmbeddedFont>()
            val usedImages = LinkedHashSet<String>()

            // The original stream may leave the graphics state unbalanced, so
            // the edits start from a state of their own.
            content += Chunk.Literal("q\n${matrixText(pageMatrix(graph, inherited))} cm\n")
            for (edit in pageEdits) {
                when (edit) {
                    is TextEdit -> {
                        val font = fonts.of(edit.font)
                        usedFonts += font
                        drawText(content, edit, font)
                    }
                    is ShapeEdit -> content += Chunk.Literal(shape(edit))
                    is InkEdit -> content += Chunk.Literal(ink(edit))
                    is EraseEdit -> Unit // handled before anything is drawn
                    is ImageEdit -> {
                        val picture = imageBytes(edit) ?: continue
                        val xObject = images.getOrPut(edit.imagePath) {
                            val number = rewriter.reserve()
                            rewriter.fillWith(number) { writeImageXObject(it, number, picture) }
                            number
                        }
                        usedImages += edit.imagePath
                        content += Chunk.Literal(image(edit, xObject))
                    }
                }
            }
            content += Chunk.Literal("Q\n")

            val erased = erase(graph, inherited, pageEdits.filterIsInstance<EraseEdit>())
            drawnPages += DrawnPage(pageNumber, page, inherited, content, usedFonts, usedImages, erased)
        }

        // Second pass: now that every glyph is known, subset each face, encode
        // the text against the subset, and attach the streams to their pages.
        val subsets = fonts.subsetUsed()
        for (drawn in drawnPages) {
            val bytes = buildString {
                for (chunk in drawn.content) {
                    when (chunk) {
                        is Chunk.Literal -> append(chunk.text)
                        is Chunk.Glyphs -> append(chunk.font.hex(chunk.text, subsets.getValue(chunk.font).oldToNewGlyph))
                    }
                }
            }.toByteArray(Charsets.ISO_8859_1)

            // The original stream is wrapped in q … Q, so whatever state it
            // leaves behind cannot reach the edits drawn after it.
            val added = rewriter.addStream("", "Q\n".toByteArray(Charsets.ISO_8859_1) + bytes, compress = true)
            val open = rewriter.addStream("", "q\n".toByteArray(Charsets.ISO_8859_1))
            val original = drawn.erased
                ?.let { listOf(PdfReference(rewriter.addStream("", it, compress = true))) }
                ?: existingContents(drawn.page)

            val entries = drawn.page.entries.toMutableMap()
            entries["Contents"] = PdfArrayObject(listOf(PdfReference(open)) + original + PdfReference(added))
            entries["Resources"] = mergedResources(
                graph = graph,
                page = drawn.inherited,
                fontNumbers = drawn.fonts.associateWith { fonts.numberOf(it, rewriter) },
                imageNumbers = drawn.images.associateWith { images.getValue(it) },
            )
            rewriter.replace(drawn.number, PdfDictionary(entries))
        }

        fonts.write(rewriter, subsets)

        val out = ByteArrayOutputStream(source.size + 4096)
        rewriter.write(out)
        return out.toByteArray()
    }

    private class DrawnPage(
        val number: Int,
        val page: PdfDictionary,
        val inherited: PdfDictionary,
        val content: List<Chunk>,
        val fonts: Set<PdfEmbeddedFont>,
        val images: Set<String>,
        /** The page's own content with the erased areas taken out, if any were. */
        val erased: ByteArray?,
    )

    /** A piece of a content stream: either final, or text awaiting its glyphs. */
    private sealed interface Chunk {
        class Literal(val text: String) : Chunk
        class Glyphs(val font: PdfEmbeddedFont, val text: String) : Chunk
    }

    /**
     * Rewrites the page's own content without whatever was drawn inside the
     * erased areas. Null when this page had none, in which case its streams are
     * carried over untouched.
     */
    private fun erase(graph: PdfObjectGraph, page: PdfDictionary, erases: List<EraseEdit>): ByteArray? {
        if (erases.isEmpty()) return null
        val matrix = pageMatrix(graph, page)
        val areas = erases.map { pageSpaceBox(matrix, it.rect) }
        val content = contentBytes(graph, page)
        if (content.isEmpty()) return null
        val resources = graph.dictionary(page["Resources"])
        return PdfContentEraser(graph, resources, areas).run(content).content
    }

    private fun contentBytes(graph: PdfObjectGraph, page: PdfDictionary): ByteArray {
        val streams = when (val contents = graph.resolve(page["Contents"])) {
            is PdfStreamObject -> listOf(contents)
            is PdfArrayObject -> contents.items.mapNotNull { graph.resolve(it) as? PdfStreamObject }
            else -> emptyList()
        }
        if (streams.isEmpty()) return ByteArray(0)
        // Joined with a newline: a token must not run into the next stream's.
        return streams.map { graph.decoded(it) }.reduce { left, right -> left + '\n'.code.toByte() + right }
    }

    /** A display rectangle as a box in the page's own space. */
    private fun pageSpaceBox(matrix: FloatArray, rect: EditRect): FloatArray {
        val corners = listOf(
            rect.left to rect.top, rect.right to rect.top,
            rect.right to rect.bottom, rect.left to rect.bottom,
        ).map { (x, y) ->
            floatArrayOf(x * matrix[0] + y * matrix[2] + matrix[4], x * matrix[1] + y * matrix[3] + matrix[5])
        }
        return floatArrayOf(
            corners.minOf { it[0] }, corners.minOf { it[1] },
            corners.maxOf { it[0] }, corners.maxOf { it[1] },
        )
    }

    // ---- drawing ------------------------------------------------------------

    /**
     * Text is laid down with a flip of its own, which cancels the page
     * matrix's: the page is drawn top-down, the glyphs are not.
     */
    private fun drawText(out: MutableList<Chunk>, edit: TextEdit, font: PdfEmbeddedFont) {
        if (edit.text.isBlank()) return
        val size = edit.sizePt.coerceAtLeast(1f)
        val lineHeight = size * LINE_HEIGHT
        var baseline = edit.rect.top + size

        out += Chunk.Literal(colorOperators(edit.colorArgb, stroke = false))
        for (line in wrap(edit.text, font, size, edit.rect.width)) {
            if (baseline > edit.rect.bottom + lineHeight) break
            if (line.isNotEmpty()) {
                font.note(line)
                out += Chunk.Literal(
                    "BT /${font.resourceName} ${number(size)} Tf " +
                        "1 0 0 -1 ${number(edit.rect.left)} ${number(baseline)} Tm <"
                )
                out += Chunk.Glyphs(font, line)
                out += Chunk.Literal("> Tj ET\n")
            }
            baseline += lineHeight
        }
    }

    private fun shape(edit: ShapeEdit): String {
        val r = edit.rect
        val out = StringBuilder()
        out.append(colorOperators(edit.strokeArgb, stroke = true))
        edit.fillArgb?.let { out.append(colorOperators(it, stroke = false)) }
        out.append(number(edit.strokeWidthPt)).append(" w\n")

        when (edit.kind) {
            ShapeKind.RECTANGLE ->
                out.append("${number(r.left)} ${number(r.top)} ${number(r.width)} ${number(r.height)} re\n")
            ShapeKind.ELLIPSE -> ellipse(out, r)
            ShapeKind.LINE, ShapeKind.ARROW -> {
                out.append("${number(r.left)} ${number(r.top)} m ${number(r.right)} ${number(r.bottom)} l\n")
                if (edit.kind == ShapeKind.ARROW) arrowHead(out, r)
            }
        }
        val paint = when {
            edit.kind == ShapeKind.LINE || edit.kind == ShapeKind.ARROW -> "S"
            edit.fillArgb != null -> "B"
            else -> "S"
        }
        return out.append(paint).append('\n').toString()
    }

    /** Four Béziers: the constant is the usual circle-to-cubic approximation. */
    private fun ellipse(out: StringBuilder, r: EditRect) {
        val kx = r.width / 2f * BEZIER
        val ky = r.height / 2f * BEZIER
        val cx = r.left + r.width / 2f
        val cy = r.top + r.height / 2f
        out.append("${number(cx)} ${number(r.top)} m\n")
        curve(out, cx + kx, r.top, r.right, cy - ky, r.right, cy)
        curve(out, r.right, cy + ky, cx + kx, r.bottom, cx, r.bottom)
        curve(out, cx - kx, r.bottom, r.left, cy + ky, r.left, cy)
        curve(out, r.left, cy - ky, cx - kx, r.top, cx, r.top)
    }

    private fun curve(out: StringBuilder, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        out.append("${number(x1)} ${number(y1)} ${number(x2)} ${number(y2)} ${number(x3)} ${number(y3)} c\n")
    }

    /** Two short strokes back from the tip, thirty degrees either side. */
    private fun arrowHead(out: StringBuilder, r: EditRect) {
        val dx = r.right - r.left
        val dy = r.bottom - r.top
        val length = kotlin.math.hypot(dx, dy).coerceAtLeast(0.001f)
        val head = (length * 0.2f).coerceAtMost(18f)
        val ux = dx / length
        val uy = dy / length
        for (angle in listOf(ARROW_ANGLE, -ARROW_ANGLE)) {
            val cos = kotlin.math.cos(angle)
            val sin = kotlin.math.sin(angle)
            val bx = r.right - head * (ux * cos - uy * sin)
            val by = r.bottom - head * (ux * sin + uy * cos)
            out.append("${number(r.right)} ${number(r.bottom)} m ${number(bx)} ${number(by)} l\n")
        }
    }

    private fun ink(edit: InkEdit): String {
        val points = edit.points
        if (points.size < 2) return ""
        val out = StringBuilder()
        out.append(colorOperators(edit.colorArgb, stroke = true))
        out.append(number(edit.strokeWidthPt)).append(" w 1 J 1 j\n")
        out.append("${number(points.first().x)} ${number(points.first().y)} m\n")
        for (point in points.drop(1)) out.append("${number(point.x)} ${number(point.y)} l\n")
        return out.append("S\n").toString()
    }

    /** The image is flipped back, so it lands the way up the person placed it. */
    private fun image(edit: ImageEdit, xObject: Int): String {
        val r = edit.rect
        return "q ${number(r.width)} 0 0 ${number(-r.height)} ${number(r.left)} ${number(r.bottom)} cm " +
            "/${imageName(xObject)} Do Q\n"
    }

    private fun colorOperators(argb: Int, stroke: Boolean): String {
        val red = ((argb shr 16) and 0xFF) / 255f
        val green = ((argb shr 8) and 0xFF) / 255f
        val blue = (argb and 0xFF) / 255f
        return "${number(red)} ${number(green)} ${number(blue)} ${if (stroke) "RG" else "rg"}\n"
    }

    /** Greedy word wrap, measured on the face the text is actually set in. */
    private fun wrap(text: String, font: PdfEmbeddedFont, size: Float, width: Float): List<String> {
        val lines = mutableListOf<String>()
        for (paragraph in text.split('\n')) {
            if (paragraph.isEmpty()) {
                lines += ""
                continue
            }
            var line = ""
            for (word in paragraph.split(' ').filter { it.isNotEmpty() }) {
                val candidate = if (line.isEmpty()) word else "$line $word"
                if (line.isEmpty() || font.widthAtOnePoint(candidate) * size <= width) {
                    line = candidate
                } else {
                    lines += line
                    line = word
                }
            }
            lines += line
        }
        return lines
    }

    // ---- the page -----------------------------------------------------------

    /**
     * Maps display points — top-left origin, the page the way up it is shown —
     * onto the page's own space, undoing the MediaBox offset and /Rotate.
     */
    private fun pageMatrix(graph: PdfObjectGraph, page: PdfDictionary): FloatArray {
        val box = graph.array(page["MediaBox"])?.mapNotNull { graph.number(it)?.toFloat() }
            ?.takeIf { it.size == 4 } ?: listOf(0f, 0f, 612f, 792f)
        val x0 = minOf(box[0], box[2])
        val y0 = minOf(box[1], box[3])
        val x1 = maxOf(box[0], box[2])
        val y1 = maxOf(box[1], box[3])

        return when (((graph.number(page["Rotate"])?.toInt() ?: 0) % 360 + 360) % 360) {
            90 -> floatArrayOf(0f, 1f, 1f, 0f, x0, y0)
            180 -> floatArrayOf(-1f, 0f, 0f, 1f, x1, y0)
            270 -> floatArrayOf(0f, -1f, -1f, 0f, x1, y1)
            else -> floatArrayOf(1f, 0f, 0f, -1f, x0, y1)
        }
    }

    private fun matrixText(matrix: FloatArray) = matrix.joinToString(" ") { number(it) }

    /** A page inherits Resources, MediaBox and Rotate from its parents. */
    private fun inheritedPage(graph: PdfObjectGraph, page: PdfDictionary): PdfDictionary {
        val merged = page.entries.toMutableMap()
        var node: PdfDictionary? = graph.dictionary(page["Parent"])
        var guard = 0
        while (node != null && guard++ < MAX_TREE_DEPTH) {
            for (key in listOf("Resources", "MediaBox", "CropBox", "Rotate")) {
                if (!merged.containsKey(key)) node[key]?.let { merged[key] = it }
            }
            node = graph.dictionary(node["Parent"])
        }
        return PdfDictionary(merged)
    }

    private fun existingContents(page: PdfDictionary): List<PdfObject> = when (val contents = page["Contents"]) {
        null -> emptyList()
        is PdfArrayObject -> contents.items
        else -> listOf(contents)
    }

    /**
     * The page's resources with the fonts and images these edits need added.
     * The original entries are kept exactly as they were — an edit must never
     * cost the page a font it was already using.
     */
    private fun mergedResources(
        graph: PdfObjectGraph,
        page: PdfDictionary,
        fontNumbers: Map<PdfEmbeddedFont, Int>,
        imageNumbers: Map<String, Int>,
    ): PdfDictionary {
        val resources = graph.dictionary(page["Resources"])?.entries?.toMutableMap() ?: mutableMapOf()

        if (fontNumbers.isNotEmpty()) {
            val fonts = graph.dictionary(resources["Font"])?.entries?.toMutableMap() ?: mutableMapOf()
            fontNumbers.forEach { (font, number) -> fonts[font.resourceName] = PdfReference(number) }
            resources["Font"] = PdfDictionary(fonts)
        }
        if (imageNumbers.isNotEmpty()) {
            val xObjects = graph.dictionary(resources["XObject"])?.entries?.toMutableMap() ?: mutableMapOf()
            imageNumbers.values.forEach { xObjects[imageName(it)] = PdfReference(it) }
            resources["XObject"] = PdfDictionary(xObjects)
        }
        return PdfDictionary(resources)
    }

    /**
     * The faces available to added text. Their resource names are deliberately
     * unlikely, so they cannot collide with a name the original file uses.
     */
    private class Fonts(faces: PdfFontFaces) {
        private val regular = load(faces.regular, "PmEdR")
        private val bold = loadOrNull(faces.bold, "PmEdB") ?: regular
        private val italic = loadOrNull(faces.italic, "PmEdI") ?: regular
        private val boldItalic = loadOrNull(faces.boldItalic, "PmEdBI") ?: bold
        private val numbers = LinkedHashMap<PdfEmbeddedFont, Int>()

        fun of(style: EditFont): PdfEmbeddedFont = when (style) {
            EditFont.REGULAR -> regular
            EditFont.BOLD -> bold
            EditFont.ITALIC -> italic
            EditFont.BOLD_ITALIC -> boldItalic
        }

        fun numberOf(font: PdfEmbeddedFont, rewriter: PdfFileRewriter): Int =
            numbers.getOrPut(font) { rewriter.reserve() }

        fun subsetUsed(): Map<PdfEmbeddedFont, TrueTypeFont.Subset> =
            listOf(regular, bold, italic, boldItalic).distinct()
                .filter { it.isUsed }
                .associateWith { it.subset() }

        fun write(rewriter: PdfFileRewriter, subsets: Map<PdfEmbeddedFont, TrueTypeFont.Subset>) {
            for ((font, number) in numbers) {
                val subset = subsets[font] ?: continue
                rewriter.fillWith(number) { font.write(it, number, subset) }
            }
        }

        private fun load(bytes: ByteArray, name: String): PdfEmbeddedFont =
            PdfEmbeddedFont(requireNotNull(TrueTypeFont.parse(bytes)) { "unreadable font" }, name)

        private fun loadOrNull(bytes: ByteArray?, name: String): PdfEmbeddedFont? =
            bytes?.let { TrueTypeFont.parse(it) }?.let { PdfEmbeddedFont(it, name) }
    }

    private companion object {
        const val LINE_HEIGHT = 1.2f
        const val BEZIER = 0.5523f
        const val ARROW_ANGLE = 0.5236f // thirty degrees
        const val MAX_TREE_DEPTH = 64
    }
}

private fun imageName(number: Int) = "PmEdIm$number"

private fun number(value: Float): String =
    String.format(Locale.US, "%.3f", value).trimEnd('0').trimEnd('.').ifEmpty { "0" }
