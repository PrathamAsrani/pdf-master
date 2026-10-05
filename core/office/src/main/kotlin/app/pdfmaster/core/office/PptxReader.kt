package app.pdfmaster.core.office

import app.pdfmaster.core.model.DocImage
import app.pdfmaster.core.model.Slide
import app.pdfmaster.core.model.SlideDeck
import app.pdfmaster.core.model.SlideRect
import app.pdfmaster.core.model.SlideShape
import app.pdfmaster.core.model.TextAlignment
import app.pdfmaster.core.model.TextRun
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Reads a .pptx into a [SlideDeck].
 *
 * Slides are read in the order the presentation lists them, not the order the
 * zip happens to hold them in. Those are different: `slide10.xml` sorts before
 * `slide2.xml` by name, and a deck whose slides were reordered in PowerPoint
 * keeps its original file names. The order lives in `p:sldIdLst`, resolved
 * through the presentation's relationships, and nowhere else.
 *
 * What is read is what a converter can honestly carry: each shape's position,
 * its text with weight, size and colour, and its pictures. Animations,
 * transitions, charts, SmartArt and embedded video have no equivalent on a PDF
 * page, so they are reported in [SlideDeck.notes] rather than half-drawn.
 */
class PptxReader {

    fun read(file: File): SlideDeck = file.inputStream().use { read(it) }

    fun read(input: InputStream): SlideDeck {
        val parts = unzip(input)
        val presentationXml = parts["ppt/presentation.xml"]
            ?: throw OfficeFormatException("This .pptx has no presentation — the file is damaged.")

        val root = parseXml(presentationXml).documentElement
        val size = root.childrenNamed("sldSz").firstOrNull()
        val widthPt = size?.attr("cx")?.toFloatOrNull()?.div(SlideDeck.EMU_PER_POINT)
            ?: SlideDeck.DEFAULT_WIDTH_PT
        val heightPt = size?.attr("cy")?.toFloatOrNull()?.div(SlideDeck.EMU_PER_POINT)
            ?: SlideDeck.DEFAULT_HEIGHT_PT

        val relationships = parts["ppt/_rels/presentation.xml.rels"]
            ?.let(::parseRelationships).orEmpty()

        val order = root.childrenNamed("sldIdLst").firstOrNull()
            ?.childrenNamed("sldId")
            ?.mapNotNull { relationships[it.relationshipId()] }
            .orEmpty()
            .map { "ppt/${it.removePrefix("/ppt/").removePrefix("../")}" }

        val paths = order.ifEmpty {
            // A deck with no slide list is damaged but still readable: fall back
            // to the slide parts themselves, in their own numeric order.
            parts.keys.filter { it.matches(SLIDE_PATH) }.sortedBy { it.slideNumber() }
        }

        val images = mutableListOf<DocImage>()
        val imageIndexByPath = mutableMapOf<String, Int>()
        val notes = sortedSetOf<String>()

        val slides = paths.mapNotNull { path ->
            val slideXml = parts[path] ?: return@mapNotNull null
            val slideRels = parts[path.relsPath()]?.let(::parseRelationships).orEmpty()
            val placeholders = placeholderBoxes(slideRels, parts)
            readSlide(slideXml, slideRels, parts, images, imageIndexByPath, notes, placeholders)
        }

        return SlideDeck(
            slides = slides,
            images = images,
            widthPt = widthPt.coerceIn(MIN_SIDE_PT, MAX_SIDE_PT),
            heightPt = heightPt.coerceIn(MIN_SIDE_PT, MAX_SIDE_PT),
            notes = notes.toList(),
        )
    }

    private fun readSlide(
        slideXml: ByteArray,
        relationships: Map<String, String>,
        parts: Map<String, ByteArray>,
        images: MutableList<DocImage>,
        imageIndexByPath: MutableMap<String, Int>,
        notes: MutableSet<String>,
        placeholders: Map<String, SlideRect>,
    ): Slide {
        val root = parseXml(slideXml).documentElement
        val tree = root.allDescendantsNamed("spTree").firstOrNull() ?: return Slide()
        val shapes = mutableListOf<SlideShape>()

        for (child in tree.children()) {
            when (child.localName()) {
                "sp" -> shapes += textShapes(child, placeholders)
                "pic" -> picture(child, relationships, parts, images, imageIndexByPath)?.let { shapes += it }
                "graphicFrame" -> notes += "A chart or table was left out."
                "grpSp" -> {
                    // A group's children carry offsets relative to the group; read
                    // their text rather than losing it, and say the layout moved.
                    for (inner in child.allDescendantsNamed("sp")) shapes += textShapes(inner, placeholders)
                    notes += "Grouped shapes were flattened."
                }
                else -> Unit
            }
        }

        if (root.allDescendantsNamed("videoFile").isNotEmpty()) notes += "Video was left out."
        if (root.allDescendantsNamed("audioFile").isNotEmpty()) notes += "Audio was left out."

        val title = shapes.filterIsInstance<SlideShape.TextBox>()
            .firstOrNull { !it.isBlank }?.text.orEmpty()
        return Slide(shapes = shapes, title = title.take(MAX_TITLE))
    }

    /**
     * One text box per paragraph, not one per shape.
     *
     * A PowerPoint shape holds a whole list in a single `txBody`, and a slide
     * turned into a page needs each line at its own position. The shape's box is
     * divided by paragraph so every line keeps somewhere to be drawn.
     */
    private fun textShapes(
        shape: Element,
        placeholders: Map<String, SlideRect>,
    ): List<SlideShape.TextBox> {
        val body = shape.childrenNamed("txBody").firstOrNull() ?: return emptyList()
        val box = shape.allDescendantsNamed("xfrm").firstOrNull().toRect()
            ?: placeholderRect(shape, placeholders)
            ?: return emptyList()

        // Only the body of a slide carries bullets by default. A title does not,
        // and a text box someone drew does not either — so a paragraph with no
        // properties of its own is bulleted here and nowhere else.
        val placeholderType = shape.allDescendantsNamed("ph").firstOrNull()?.attr("type")
        val bulletsByDefault = shape.allDescendantsNamed("ph").isNotEmpty() &&
            placeholderType !in TITLE_TYPES && placeholderType != "ctrTitle"

        val paragraphs = body.childrenNamed("p")
        if (paragraphs.isEmpty()) return emptyList()

        val lineHeight = box.heightPt / paragraphs.size.coerceAtLeast(1)
        return paragraphs.mapIndexedNotNull { index, paragraph ->
            val runs = paragraph.childrenNamed("r").mapNotNull { run ->
                val text = run.childrenNamed("t").joinToString("") { it.textContent.orEmpty() }
                if (text.isEmpty()) null else run.toTextRun(text)
            }
            if (runs.isEmpty()) return@mapIndexedNotNull null

            val properties = paragraph.childrenNamed("pPr").firstOrNull()
            SlideShape.TextBox(
                rect = SlideRect(
                    leftPt = box.leftPt,
                    topPt = box.topPt + index * lineHeight,
                    widthPt = box.widthPt,
                    heightPt = lineHeight,
                ),
                runs = runs,
                alignment = when (properties?.attr("algn")) {
                    "ctr" -> TextAlignment.CENTER
                    "r" -> TextAlignment.END
                    else -> TextAlignment.START
                },
                sizePt = runs.firstOrNull { it.sizePt > 0f }?.sizePt
                    ?: defaultSize(placeholderType, properties?.attr("lvl")?.toIntOrNull() ?: 0),
                indent = properties?.attr("lvl")?.toIntOrNull()?.coerceIn(0, MAX_LEVEL) ?: 0,
                // Explicitly bulletless is the only reliable "no bullet": every
                // other case inherits whatever the layout says.
                bulleted = if (properties == null) {
                    bulletsByDefault
                } else {
                    properties.childrenNamed("buNone").isEmpty() &&
                        (bulletsByDefault || properties.childrenNamed("buChar").isNotEmpty() ||
                            properties.childrenNamed("buAutoNum").isNotEmpty())
                },
            )
        }
    }

    /**
     * The size a placeholder's text is set at when nothing says otherwise.
     *
     * A run in a real deck usually carries no `sz`: the size lives in the
     * layout's list style, and behind that in the master's, and behind that in
     * PowerPoint's own defaults. Chasing all three is a great deal of code for
     * a number that barely varies, so these are PowerPoint's defaults — a 44pt
     * title, 32pt subtitle, 28pt body shrinking by level. Falling back to one
     * body size instead put every title on a converted deck at 18pt, which is
     * the difference between a slide and a paragraph.
     */
    private fun defaultSize(placeholderType: String?, level: Int): Float = when {
        placeholderType in TITLE_TYPES -> TITLE_SIZE_PT
        placeholderType == "subTitle" -> SUBTITLE_SIZE_PT
        placeholderType == null -> BODY_SIZE_PT
        else -> (BODY_SIZE_PT - level * LEVEL_STEP_PT).coerceAtLeast(MIN_BODY_SIZE_PT)
    }

    /**
     * Where a placeholder sits, taken from the layout it belongs to.
     *
     * The title and body of nearly every real slide are placeholders: they hold
     * the text but no `a:xfrm`, because their position lives in the slide
     * layout — and the layout's in the master. A reader that wants an `xfrm` on
     * the shape itself therefore finds nothing on the two shapes that matter
     * most, and reads the slide as empty.
     */
    private fun placeholderRect(shape: Element, placeholders: Map<String, SlideRect>): SlideRect? {
        val ph = shape.allDescendantsNamed("ph").firstOrNull() ?: return null
        val index = ph.attr("idx")
        val type = ph.attr("type") ?: "body"
        return placeholders["idx:$index"]
            ?: placeholders["type:$type"]
            // A title is a title whatever the layout called it.
            ?: placeholders["type:title"]?.takeIf { type in TITLE_TYPES }
            ?: placeholders["type:body"]
    }

    /**
     * Every placeholder position the slide can inherit, keyed by index and by
     * type. The layout is read first and the master behind it, so a layout that
     * only overrides some placeholders still gets the rest.
     */
    private fun placeholderBoxes(
        slideRels: Map<String, String>,
        parts: Map<String, ByteArray>,
    ): Map<String, SlideRect> {
        val layoutPath = slideRels.values
            .firstOrNull { it.contains("slideLayout") }
            ?.let { "ppt/${it.removePrefix("/ppt/").removePrefix("../")}" }
            ?: return emptyMap()

        val boxes = mutableMapOf<String, SlideRect>()

        // The master first, so the layout's own values overwrite it.
        parts[layoutPath.relsPath()]?.let(::parseRelationships)?.values
            ?.firstOrNull { it.contains("slideMaster") }
            ?.let { "ppt/${it.removePrefix("/ppt/").removePrefix("../")}" }
            ?.let { parts[it] }
            ?.let { collectPlaceholders(it, boxes) }

        parts[layoutPath]?.let { collectPlaceholders(it, boxes) }
        return boxes
    }

    private fun collectPlaceholders(xml: ByteArray, into: MutableMap<String, SlideRect>) {
        val root = runCatching { parseXml(xml).documentElement }.getOrNull() ?: return
        for (shape in root.allDescendantsNamed("sp")) {
            val ph = shape.allDescendantsNamed("ph").firstOrNull() ?: continue
            val rect = shape.allDescendantsNamed("xfrm").firstOrNull().toRect() ?: continue
            ph.attr("idx")?.let { into["idx:$it"] = rect }
            ph.attr("type")?.let { into["type:$it"] = rect }
            // A layout's first unnamed placeholder is its body.
            if (ph.attr("type") == null && ph.attr("idx") != null) into.putIfAbsent("type:body", rect)
        }
    }

    private fun Element.toTextRun(text: String): TextRun {
        val properties = childrenNamed("rPr").firstOrNull()
        val colour = properties?.childrenNamed("solidFill")?.firstOrNull()
            ?.childrenNamed("srgbClr")?.firstOrNull()?.attr("val")
            ?.toIntOrNull(16) ?: TextRun.NO_COLOR
        return TextRun(
            text = text,
            bold = properties?.attr("b").isTrue(),
            italic = properties?.attr("i").isTrue(),
            underline = properties?.attr("u")?.let { it != "none" } ?: false,
            // DrawingML states a type size in hundredths of a point.
            sizePt = properties?.attr("sz")?.toFloatOrNull()?.div(100f) ?: 0f,
            colorRgb = colour,
        )
    }

    private fun picture(
        pic: Element,
        relationships: Map<String, String>,
        parts: Map<String, ByteArray>,
        images: MutableList<DocImage>,
        imageIndexByPath: MutableMap<String, Int>,
    ): SlideShape.Picture? {
        val rect = pic.allDescendantsNamed("xfrm").firstOrNull().toRect() ?: return null
        val relId = pic.allDescendantsNamed("blip").firstOrNull()?.relationshipId() ?: return null
        val target = relationships[relId] ?: return null
        val path = "ppt/${target.removePrefix("/ppt/").removePrefix("../")}"
        val bytes = parts[path] ?: return null

        val index = imageIndexByPath.getOrPut(path) {
            images += DocImage(bytes = bytes, mimeType = path.mimeType())
            images.size - 1
        }
        return SlideShape.Picture(rect = rect, imageIndex = index)
    }

    /** An `a:xfrm`'s offset and extent, in points. */
    private fun Element?.toRect(): SlideRect? {
        val offset = this?.childrenNamed("off")?.firstOrNull()
        val extent = this?.childrenNamed("ext")?.firstOrNull() ?: return null
        val width = extent.attr("cx")?.toFloatOrNull() ?: return null
        val height = extent.attr("cy")?.toFloatOrNull() ?: return null
        return SlideRect(
            leftPt = (offset?.attr("x")?.toFloatOrNull() ?: 0f) / SlideDeck.EMU_PER_POINT,
            topPt = (offset?.attr("y")?.toFloatOrNull() ?: 0f) / SlideDeck.EMU_PER_POINT,
            widthPt = width / SlideDeck.EMU_PER_POINT,
            heightPt = height / SlideDeck.EMU_PER_POINT,
        )
    }

    private fun Element.relationshipId(): String? =
        attr("embed") ?: attr("id") ?: getAttribute("r:embed").takeIf { it.isNotEmpty() }
            ?: getAttribute("r:id").takeIf { it.isNotEmpty() }

    private fun String?.isTrue(): Boolean = this == "1" || this == "true"

    private fun String.mimeType(): String = when {
        endsWith(".png", true) -> "image/png"
        endsWith(".gif", true) -> "image/gif"
        endsWith(".bmp", true) -> "image/bmp"
        endsWith(".webp", true) -> "image/webp"
        else -> "image/jpeg"
    }

    /** `ppt/slides/slide3.xml` -> `ppt/slides/_rels/slide3.xml.rels` */
    private fun String.relsPath(): String =
        substringBeforeLast('/') + "/_rels/" + substringAfterLast('/') + ".rels"

    private fun String.slideNumber(): Int =
        substringAfterLast("slide").substringBefore(".").toIntOrNull() ?: 0

    private fun parseRelationships(bytes: ByteArray): Map<String, String> =
        parseXml(bytes).documentElement.childrenNamed("Relationship").mapNotNull { element ->
            val id = element.getAttribute("Id")
            val target = element.getAttribute("Target")
            if (id.isNullOrEmpty() || target.isNullOrEmpty()) null else id to target
        }.toMap()

    private fun unzip(input: InputStream): Map<String, ByteArray> {
        val parts = mutableMapOf<String, ByteArray>()
        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            var total = 0L
            while (entry != null) {
                if (!entry.isDirectory) {
                    val bytes = zip.readBytes()
                    total += bytes.size
                    if (total > MAX_UNPACKED_BYTES) {
                        throw OfficeFormatException("This presentation is too large to open.")
                    }
                    parts[entry.name] = bytes
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        if (parts.isEmpty()) throw OfficeFormatException("This file is not a readable .pptx.")
        return parts
    }

    private fun parseXml(bytes: ByteArray) =
        builderFactory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))

    private companion object {
        const val MAX_UNPACKED_BYTES = 256L * 1024 * 1024
        const val MAX_TITLE = 120
        const val MAX_LEVEL = 8

        /** A slide smaller than a postage stamp or larger than a wall is a broken file. */
        const val MIN_SIDE_PT = 36f
        const val MAX_SIDE_PT = 14400f

        val SLIDE_PATH = Regex("ppt/slides/slide\\d+\\.xml")

        /** Every name PowerPoint uses for the heading of a slide. */
        val TITLE_TYPES = setOf("title", "ctrTitle")

        /** PowerPoint's own default type sizes, used when nothing states one. */
        const val TITLE_SIZE_PT = 44f
        const val SUBTITLE_SIZE_PT = 32f
        const val BODY_SIZE_PT = 28f
        const val LEVEL_STEP_PT = 4f
        const val MIN_BODY_SIZE_PT = 14f

        /**
         * External entities are off: a presentation is data, and a parser that
         * will open a file or a URL named inside one turns a converter into a
         * way to read the private storage of the app running it.
         */
        val builderFactory: DocumentBuilderFactory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setXIncludeAware(false) }
        }
    }
}
