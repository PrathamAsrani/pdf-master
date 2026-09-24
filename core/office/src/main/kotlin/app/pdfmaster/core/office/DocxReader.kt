package app.pdfmaster.core.office

import app.pdfmaster.core.model.DocBlock
import app.pdfmaster.core.model.DocImage
import app.pdfmaster.core.model.PageSetup
import app.pdfmaster.core.model.ParagraphStyle
import app.pdfmaster.core.model.RichDocument
import app.pdfmaster.core.model.TextAlignment
import app.pdfmaster.core.model.TextRun
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Reads a .docx into a [RichDocument].
 *
 * A .docx is a zip of XML parts, so this needs no library: `java.util.zip` opens
 * the container and `javax.xml.parsers` — present on both Android and the JVM,
 * which is why this module is plain Kotlin and its tests need no device — reads
 * the parts. Nothing here touches the network, and an unknown part is skipped
 * rather than fetched.
 *
 * Elements are matched on local name only. The `w:` prefix is a convention, not
 * a guarantee; documents written by Pages, Google Docs and LibreOffice all bind
 * the same namespaces to different prefixes, and matching the prefix would read
 * some files as empty.
 */
class DocxReader {

    /**
     * The section's sheet, read before the paragraphs even though Word records
     * it after them. An indent only means something as a fraction of the measure,
     * and the measure comes from here.
     */
    private var page: PageSetup = PageSetup()

    fun read(file: File): RichDocument = file.inputStream().use { read(it) }

    fun read(input: InputStream): RichDocument {
        val parts = unzip(input)
        val documentXml = parts["word/document.xml"]
            ?: throw OfficeFormatException("This .docx has no word/document.xml — the file is damaged.")

        val relationships = parts["word/_rels/document.xml.rels"]?.let(::parseRelationships).orEmpty()
        val numbering = parts["word/numbering.xml"]?.let(::parseNumbering).orEmpty()

        val images = mutableListOf<DocImage>()
        val imageIndexByRelId = mutableMapOf<String, Int>()
        val notes = mutableListOf<String>()

        val body = parseXml(documentXml).documentElement.childrenNamed("body").firstOrNull()
            ?: throw OfficeFormatException("This .docx has no document body.")

        // Numbered lists restart per list; the reader owns the counters because
        // the writers must not have to understand Word's numbering machinery.
        val listCounters = mutableMapOf<String, Int>()
        val blocks = mutableListOf<DocBlock>()
        val bodySize = bodyTextSize(body)

        // The sheet the author set, taken first: skipping it is how a Letter
        // document comes back on A4 with every line breaking somewhere new.
        page = body.childrenNamed("sectPr").firstOrNull()?.let { readPageSetup(it) } ?: PageSetup()

        for (child in body.children()) {
            when (child.localName()) {
                "p" -> blocks += readParagraph(
                    child, numbering, listCounters, relationships, parts, images, imageIndexByRelId, notes,
                    bodySize,
                )
                "tbl" -> readTable(child)?.let { blocks += it }
                "sectPr" -> Unit // already read
            }
        }

        if (parts.keys.any { it.startsWith("word/footnotes") } && blocks.isNotEmpty()) {
            notes += "Footnotes were left out."
        }
        if (parts.containsKey("word/header1.xml") || parts.containsKey("word/footer1.xml")) {
            notes += "Headers and footers were left out."
        }

        return RichDocument(
            blocks = blocks.trimBlankEdges(),
            images = images,
            notes = notes,
            page = page,
        )
    }

    /**
     * The section's sheet and margins, in points.
     *
     * Word measures both in twips — twentieths of a point — so US Letter is
     * 12240 × 15840 and a one-inch margin is 1440. A missing element keeps the
     * default rather than collapsing to zero, because a document with no pgMar
     * is a document using Word's normal margins, not one with none.
     */
    private fun readPageSetup(sectPr: Element): PageSetup? {
        val size = sectPr.childrenNamed("pgSz").firstOrNull()
        val margin = sectPr.childrenNamed("pgMar").firstOrNull()
        if (size == null && margin == null) return null

        fun points(value: String?): Float? =
            value?.toFloatOrNull()?.div(TWIPS_PER_POINT)?.takeIf { it > 0f }

        val default = PageSetup()
        return PageSetup(
            widthPt = points(size?.attr("w")) ?: default.widthPt,
            heightPt = points(size?.attr("h")) ?: default.heightPt,
            marginLeftPt = points(margin?.attr("left")) ?: default.marginLeftPt,
            marginRightPt = points(margin?.attr("right")) ?: default.marginRightPt,
            marginTopPt = points(margin?.attr("top")) ?: default.marginTopPt,
            marginBottomPt = points(margin?.attr("bottom")) ?: default.marginBottomPt,
        )
    }

    // ---- paragraphs ---------------------------------------------------------

    private fun readParagraph(
        p: Element,
        numbering: Map<String, Boolean>,
        listCounters: MutableMap<String, Int>,
        relationships: Map<String, String>,
        parts: Map<String, ByteArray>,
        images: MutableList<DocImage>,
        imageIndexByRelId: MutableMap<String, Int>,
        notes: MutableList<String>,
        bodySize: Int,
    ): List<DocBlock> {
        val properties = p.childrenNamed("pPr").firstOrNull()
        val styleId = properties?.childrenNamed("pStyle")?.firstOrNull()?.attr("val").orEmpty()
        val numberProperties = properties?.childrenNamed("numPr")?.firstOrNull()
        val numId = numberProperties?.childrenNamed("numId")?.firstOrNull()?.attr("val")
        // A list numbered by its style carries its depth in the style's name
        // instead of an `ilvl`: ListBullet2 is one level in.
        val level = numberProperties?.childrenNamed("ilvl")?.firstOrNull()?.attr("val")?.toIntOrNull()
            ?: styleLevel(styleId)

        var style = styleFor(styleId)
        var number = 0
        if (numId != null) {
            val bulleted = numbering[numId] ?: true
            style = if (bulleted) ParagraphStyle.BULLET else ParagraphStyle.NUMBERED
            if (!bulleted) {
                val key = "$numId:$level"
                number = (listCounters[key] ?: 0) + 1
                listCounters[key] = number
            }
        } else if (style == ParagraphStyle.NUMBERED) {
            // Numbered by its style, with no numbering to point at, so the
            // count is kept against the style and level instead.
            val key = "style:$styleId:${styleLevel(styleId)}"
            number = (listCounters[key] ?: 0) + 1
            listCounters[key] = number
        } else if (style != ParagraphStyle.BULLET) {
            // Once a list ends, the next one starts from 1 again.
            listCounters.clear()
        }

        if (style == ParagraphStyle.BODY && numId == null) {
            style = inferHeading(p, bodySize)
        }

        // An empty paragraph with a bottom border is not a paragraph — it is a
        // horizontal rule. Word has no line object and this is what it inserts
        // for one, which is why the coloured rules under a résumé's section
        // headings arrive here rather than as anything line-shaped.
        val bottomBorder = properties?.childrenNamed("pBdr")?.firstOrNull()
            ?.childrenNamed("bottom")?.firstOrNull()
        if (bottomBorder != null && !p.hasVisibleText()) {
            // A border is as wide as its paragraph, so a right indent is how far
            // short of the margin the line stops.
            val shortBy = (properties.childrenNamed("ind").firstOrNull()?.attr("right")
                ?.toFloatOrNull() ?: 0f) / TWIPS_PER_POINT
            return listOf(
                DocBlock.Rule(
                    colorRgb = bottomBorder.attr("color")
                        ?.takeIf { it.length == 6 && !it.equals("auto", true) }
                        ?.toIntOrNull(16) ?: TextRun.NO_COLOR,
                    // w:sz on a border is in eighths of a point, not half-points.
                    thicknessPt = (bottomBorder.attr("sz")?.toFloatOrNull() ?: 8f) / 8f,
                    widthFraction = (1f - shortBy / page.contentWidthPt).coerceIn(0.1f, 1f),
                ),
            )
        }

        val alignment = when (properties?.childrenNamed("jc")?.firstOrNull()?.attr("val")) {
            "center" -> TextAlignment.CENTER
            "right", "end" -> TextAlignment.END
            else -> TextAlignment.START
        }
        val spacing = properties?.childrenNamed("spacing")?.firstOrNull()
        fun twipsToPoints(value: String?): Float =
            (value?.toFloatOrNull() ?: 0f).div(TWIPS_PER_POINT).coerceIn(0f, MAX_SPACING_POINTS)
        val indentElement = properties?.childrenNamed("ind")?.firstOrNull()
        val indentPt = twipsToPoints(indentElement?.attr("left"))
        val hangingPt = twipsToPoints(indentElement?.attr("hanging"))
        val hasRightTab = properties?.childrenNamed("tabs")?.firstOrNull()
            ?.childrenNamed("tab")?.any { it.attr("val") == "right" } == true

        val runs = mutableListOf<TextRun>()
        val out = mutableListOf<DocBlock>()

        // A break can be declared on the paragraph rather than inside it, and
        // that is what most writers emit for "start this heading on a new page".
        if (properties?.childrenNamed("pageBreakBefore")?.firstOrNull()?.let {
                it.attr("val").let { value -> value == null || value == "1" || value == "true" }
            } == true
        ) {
            out += DocBlock.PageBreak
        }

        fun paragraph(text: List<TextRun>): DocBlock.Text {
            // A marker typed at the front of the line and tabbed away from the
            // text is a list, whoever wrote the file. Lifting it out of the text
            // is what stops a reader drawing a bullet in front of a bullet.
            val split = text.splitLeadingMarker()
            val marker = split?.first.orEmpty()
            return DocBlock.Text(
                runs = split?.second ?: text,
                style = when {
                    style.isList || marker.isEmpty() -> style
                    marker.first().isDigit() -> ParagraphStyle.NUMBERED
                    else -> ParagraphStyle.BULLET
                },
                indent = level,
                number = number,
                alignment = alignment,
                spaceBeforePt = twipsToPoints(spacing?.attr("before")),
                spaceAfterPt = twipsToPoints(spacing?.attr("after")),
                hasRightTab = hasRightTab,
                indentPt = indentPt,
                marker = marker,
                hangingIndentPt = hangingPt,
            )
        }

        fun flush() {
            val merged = runs.merged()
            if (merged.isNotEmpty()) {
                out += paragraph(merged)
            } else if (out.none { it is DocBlock.Text }) {
                // A genuinely empty paragraph is vertical space the author asked for.
                out += paragraph(emptyList())
            }
            runs.clear()
            number = 0
        }

        for (node in p.descendantRunsAndBreaks()) {
            when (node.localName()) {
                "r" -> runs += readRun(node, relationships, parts, images, imageIndexByRelId, notes, out, ::flush)
                "br" -> if (node.attr("type") == "page") {
                    flush()
                    out += DocBlock.PageBreak
                }
            }
        }
        flush()
        return out
    }

    private fun readRun(
        r: Element,
        relationships: Map<String, String>,
        parts: Map<String, ByteArray>,
        images: MutableList<DocImage>,
        imageIndexByRelId: MutableMap<String, Int>,
        notes: MutableList<String>,
        out: MutableList<DocBlock>,
        flush: () -> Unit,
    ): List<TextRun> {
        val properties = r.childrenNamed("rPr").firstOrNull()
        val bold = properties?.hasToggle("b") == true
        val italic = properties?.hasToggle("i") == true
        val underline = properties?.childrenNamed("u")?.firstOrNull()?.attr("val")
            ?.let { it != "none" } == true
        // Word stores type in half-points and colour as RRGGBB, or "auto".
        val sizePt = properties?.childrenNamed("sz")?.firstOrNull()?.attr("val")
            ?.toFloatOrNull()?.let { it / 2f } ?: 0f
        val colorRgb = properties?.childrenNamed("color")?.firstOrNull()?.attr("val")
            ?.takeIf { it.length == 6 && !it.equals("auto", true) }
            ?.toIntOrNull(16) ?: TextRun.NO_COLOR

        val pieces = mutableListOf<TextRun>()
        for (node in r.children()) {
            when (node.localName()) {
                "t" -> pieces += TextRun(
                    node.textContent ?: "", bold, italic, underline, sizePt, colorRgb,
                )
                "tab" -> pieces += TextRun("\t", bold, italic, underline, sizePt, colorRgb)
                "br" -> if (node.attr("type") == "page") {
                    flush()
                    out += DocBlock.PageBreak
                } else {
                    pieces += TextRun("\n", bold, italic, underline, sizePt, colorRgb)
                }
                "drawing", "pict", "object" -> {
                    val relId = node.findEmbedId()
                    if (relId != null) {
                        val index = imageIndexByRelId.getOrPut(relId) {
                            val target = relationships[relId]
                            val bytes = target?.let { parts[resolvePart(it)] }
                            if (bytes == null) {
                                -1
                            } else {
                                images += DocImage(bytes, mimeFor(target), 0, 0)
                                images.size - 1
                            }
                        }
                        if (index >= 0) {
                            flush()
                            out += DocBlock.Picture(index)
                        } else if (notes.none { it.startsWith("An image") }) {
                            notes += "An image could not be read and was left out."
                        }
                    }
                }
            }
        }
        return pieces
    }

    // ---- headings that were never given a style name ------------------------

    /**
     * The size, in half-points, that most of this document's text is set at.
     *
     * Plenty of real .docx files carry no named styles at all: Pages, TextEdit
     * and anything that exported from HTML give a heading its appearance with a
     * larger `w:sz` and a `w:b` instead of `w:pStyle`. Reading only `pStyle`
     * turns every one of those headings into body text, so the body size has to
     * be established first and everything else measured against it. Weighted by
     * how much text is set at each size, because the commonest *size* and the
     * commonest *paragraph* are not the same thing in a document of headings.
     */
    private fun bodyTextSize(body: Element): Int {
        val weightBySize = mutableMapOf<Int, Int>()
        for (paragraph in body.allDescendantsNamed("p") + body.childrenNamed("p")) {
            for (run in paragraph.childrenNamed("r")) {
                val size = run.runSizeHalfPoints() ?: continue
                val length = run.childrenNamed("t").sumOf { (it.textContent ?: "").length }
                if (length > 0) weightBySize[size] = (weightBySize[size] ?: 0) + length
            }
        }
        return weightBySize.maxByOrNull { it.value }?.key ?: DEFAULT_BODY_HALF_POINTS
    }

    private fun inferHeading(p: Element, bodySize: Int): ParagraphStyle {
        val runs = p.descendantRunsAndBreaks().filter { it.localName() == "r" }
        if (runs.isEmpty()) return ParagraphStyle.BODY

        val text = runs.flatMap { it.childrenNamed("t") }.joinToString("") { it.textContent ?: "" }
        if (text.isBlank() || text.length > MAX_HEADING_LENGTH) return ParagraphStyle.BODY

        val sizes = runs.mapNotNull { it.runSizeHalfPoints() }
        val largest = sizes.maxOrNull() ?: bodySize
        val bold = runs.all { run ->
            val hasText = run.childrenNamed("t").any { !(it.textContent ?: "").isBlank() }
            !hasText || run.childrenNamed("rPr").firstOrNull()?.hasToggle("b") == true
        }

        // Size alone is not a heading. A document that sets one phrase large and
        // red in the middle of its body text means exactly that, and calling it
        // a heading gives it heading weight and spacing it never asked for.
        // Every heading a real document fakes this way is also bold, so bold is
        // what separates the two.
        if (!bold) return ParagraphStyle.BODY

        val ratio = largest.toDouble() / bodySize.coerceAtLeast(1)
        return when {
            ratio >= 1.5 -> ParagraphStyle.HEADING_1
            ratio >= 1.25 -> ParagraphStyle.HEADING_2
            ratio >= 1.12 -> ParagraphStyle.HEADING_3
            // Same size but bold and short: a run-in heading, not a sentence.
            bold && text.length <= MAX_BOLD_HEADING_LENGTH -> ParagraphStyle.HEADING_3
            else -> ParagraphStyle.BODY
        }
    }

    private fun Element.runSizeHalfPoints(): Int? =
        childrenNamed("rPr").firstOrNull()
            ?.childrenNamed("sz")?.firstOrNull()
            ?.attr("val")?.toIntOrNull()

    // ---- tables -------------------------------------------------------------

    private fun readTable(tbl: Element): DocBlock.Table? {
        val rows = tbl.childrenNamed("tr").map { tr ->
            tr.childrenNamed("tc").map { tc ->
                // A cell may hold several paragraphs, and a nested table; both
                // are flattened to one line of runs, because the PDF writer
                // draws a fixed grid and cannot grow a cell to fit.
                tc.allDescendantsNamed("t")
                    .map { TextRun(it.textContent ?: "") }
                    .merged()
            }
        }
        return if (rows.isEmpty() || rows.all { row -> row.all { it.isEmpty() } }) null
        else DocBlock.Table(rows)
    }

    // ---- parts --------------------------------------------------------------

    private fun parseRelationships(bytes: ByteArray): Map<String, String> =
        parseXml(bytes).documentElement.childrenNamed("Relationship").mapNotNull { element ->
            val id = element.getAttribute("Id")
            val target = element.getAttribute("Target")
            if (id.isNullOrEmpty() || target.isNullOrEmpty()) null else id to target
        }.toMap()

    /** numId -> true when that list is bulleted rather than numbered. */
    private fun parseNumbering(bytes: ByteArray): Map<String, Boolean> {
        val root = parseXml(bytes).documentElement

        val bulletByAbstractId = root.childrenNamed("abstractNum").associate { abstract ->
            val id = abstract.attr("abstractNumId").orEmpty()
            val firstFormat = abstract.childrenNamed("lvl")
                .firstOrNull()
                ?.childrenNamed("numFmt")?.firstOrNull()?.attr("val")
            id to (firstFormat == null || firstFormat == "bullet" || firstFormat == "none")
        }

        return root.childrenNamed("num").associate { num ->
            val numId = num.attr("numId").orEmpty()
            val abstractId = num.childrenNamed("abstractNumId").firstOrNull()?.attr("val").orEmpty()
            numId to (bulletByAbstractId[abstractId] ?: true)
        }
    }

    /**
     * The paragraph style a named style implies.
     *
     * The list names matter as much as the heading ones. Word, Google Docs and
     * every library that writes .docx give a list item `ListBullet`,
     * `ListNumber` or `ListParagraph` and define the numbering in the *style*
     * rather than on the paragraph — there is no `w:numPr` to find. Matching
     * only `ListParagraph` left every one of those as body text, which is a
     * document arriving with all its bullets missing.
     */
    private fun styleFor(styleId: String): ParagraphStyle = when {
        styleId.equals("Title", true) -> ParagraphStyle.TITLE
        styleId.equals("Subtitle", true) -> ParagraphStyle.HEADING_2
        styleId.startsWith("Heading", true) || styleId.startsWith("berschrift", true) ->
            when (styleId.filter { it.isDigit() }.toIntOrNull() ?: 1) {
                1 -> ParagraphStyle.HEADING_1
                2 -> ParagraphStyle.HEADING_2
                else -> ParagraphStyle.HEADING_3
            }
        styleId.contains("Quote", true) -> ParagraphStyle.QUOTE
        // Checked before the bullet names: "ListNumber" also contains "List".
        styleId.replace(" ", "").startsWith("ListNumber", true) ||
            styleId.replace(" ", "").startsWith("ListParagraphNumber", true) ->
            ParagraphStyle.NUMBERED
        styleId.replace(" ", "").startsWith("ListBullet", true) ||
            styleId.replace(" ", "").startsWith("ListContinue", true) ||
            styleId.contains("ListParagraph", true) -> ParagraphStyle.BULLET
        else -> ParagraphStyle.BODY
    }

    /**
     * The nesting level a list style carries in its name: `ListBullet2` is one
     * level in, `ListBullet` is at the margin. Word numbers these from 2, so
     * the digit is one more than the indent it means.
     */
    private fun styleLevel(styleId: String): Int {
        val digits = styleId.takeLastWhile { it.isDigit() }.toIntOrNull() ?: return 0
        return (digits - 1).coerceIn(0, MAX_LIST_LEVEL)
    }

    private fun resolvePart(target: String): String {
        val cleaned = target.removePrefix("/").removePrefix("word/")
        return "word/$cleaned"
    }

    private fun mimeFor(target: String): String = when (target.substringAfterLast('.').lowercase()) {
        "png" -> "image/png"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        "webp" -> "image/webp"
        else -> "image/jpeg"
    }

    private fun unzip(input: InputStream): Map<String, ByteArray> {
        val parts = mutableMapOf<String, ByteArray>()
        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            var total = 0L
            while (entry != null) {
                if (!entry.isDirectory) {
                    val bytes = zip.readBytes()
                    total += bytes.size
                    // A zip that claims to be a document but expands without
                    // bound is a malformed file, not a document to render.
                    if (total > MAX_UNPACKED_BYTES) {
                        throw OfficeFormatException("This document is too large to open.")
                    }
                    parts[entry.name] = bytes
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        if (parts.isEmpty()) throw OfficeFormatException("This file is not a readable .docx.")
        return parts
    }

    private fun parseXml(bytes: ByteArray) = builderFactory.newDocumentBuilder()
        .parse(ByteArrayInputStream(bytes))

    private companion object {
        const val MAX_UNPACKED_BYTES = 256L * 1024 * 1024

        /** Word measures pages, margins, indents and spacing in twips. */
        const val TWIPS_PER_POINT = 20f

        /** Spacing beyond this is a mistake in the file, not a layout. */
        const val MAX_SPACING_POINTS = 200f

        /** 11pt, Word's default, used when a document never states a size. */
        const val DEFAULT_BODY_HALF_POINTS = 22
        const val MAX_HEADING_LENGTH = 140

        /** Deeper than this and a list is drawn at the same indent anyway. */
        const val MAX_LIST_LEVEL = 4
        const val MAX_BOLD_HEADING_LENGTH = 80

        /**
         * External entities are off: a document is data, and a parser that will
         * open a file or a URL named inside one turns a converter into a way to
         * read the private storage of the app running it.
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

/** The file is not the format it claims to be, in terms the UI can show a person. */
class OfficeFormatException(message: String) : Exception(message)

// ---- small DOM helpers, shared with the writer ------------------------------

internal fun Node.localName(): String = localName ?: nodeName?.substringAfterLast(':') ?: ""

internal fun Element.children(): List<Element> {
    val out = mutableListOf<Element>()
    val nodes = childNodes
    for (i in 0 until nodes.length) (nodes.item(i) as? Element)?.let(out::add)
    return out
}

internal fun Element.childrenNamed(name: String): List<Element> = children().filter { it.localName() == name }

internal fun Element.allDescendantsNamed(name: String): List<Element> {
    val out = mutableListOf<Element>()
    fun walk(element: Element) {
        if (element.localName() == name) out += element
        element.children().forEach(::walk)
    }
    children().forEach(::walk)
    return out
}

/**
 * Runs in document order, plus the page breaks between them. Runs can sit inside
 * a hyperlink, a smart tag or a revision mark, so a flat pass over the
 * paragraph's own children would miss text that is plainly visible in Word.
 */
internal fun Element.descendantRunsAndBreaks(): List<Element> {
    val out = mutableListOf<Element>()
    fun walk(element: Element) {
        when (element.localName()) {
            "r" -> { out += element; return }
            "pPr", "rPr" -> return
            "del" -> return // deleted text is not in the document any more
        }
        element.children().forEach(::walk)
    }
    children().forEach(::walk)
    return out
}

internal fun Element.attr(name: String): String? {
    val attributes = attributes ?: return null
    for (i in 0 until attributes.length) {
        val item = attributes.item(i)
        if (item.localName() == name) return item.nodeValue
    }
    return null
}

/**
 * `<w:b/>`, `<w:b w:val="1"/>` and `<w:b w:val="0"/>` all appear in the wild and
 * the last one means *not* bold — an absent val is on, an explicit false is off.
 */
internal fun Element.hasToggle(name: String): Boolean {
    val toggle = childrenNamed(name).firstOrNull() ?: return false
    return when (toggle.attr("val")) {
        null, "1", "true", "on" -> true
        else -> false
    }
}

/**
 * Whether this paragraph puts any ink on the page.
 *
 * Used to tell a rule from a paragraph: both are `w:p`, and the only thing that
 * separates "a line under this heading" from "a bordered paragraph" is whether
 * there is text inside it.
 */
internal fun Element.hasVisibleText(): Boolean = descendantRunsAndBreaks()
    .filter { it.localName() == "r" }
    .any { run ->
        run.childrenNamed("t").any { !(it.textContent ?: "").isBlank() } ||
            run.children().any { it.localName() in setOf("drawing", "pict", "object") }
    }

/** The r:embed / r:id of whatever image this drawing points at. */
internal fun Element.findEmbedId(): String? {
    attr("embed")?.let { return it }
    if (localName() == "imagedata" || localName() == "blip") attr("id")?.let { return it }
    for (child in children()) child.findEmbedId()?.let { return it }
    return null
}

/** Joins neighbouring runs that look identical, so the writers emit less. */
internal fun List<TextRun>.merged(): List<TextRun> {
    val out = mutableListOf<TextRun>()
    for (run in this) {
        if (run.text.isEmpty()) continue
        val last = out.lastOrNull()
        if (last != null && last.bold == run.bold && last.italic == run.italic &&
            last.underline == run.underline && last.sizePt == run.sizePt &&
            last.colorRgb == run.colorRgb
        ) {
            out[out.size - 1] = last.copy(text = last.text + run.text)
        } else {
            out += run
        }
    }
    return out
}

/**
 * A list marker typed at the front of a paragraph and separated from the text by
 * a tab, lifted back out. Returns null when the paragraph does not start that way.
 */
internal fun List<TextRun>.splitLeadingMarker(): Pair<String, List<TextRun>>? {
    val head = firstOrNull { it.text.isNotEmpty() } ?: return null
    val tab = head.text.indexOf('\t')
    if (tab <= 0) return null
    val candidate = head.text.substring(0, tab)
    if (!candidate.isListMarker()) return null

    val rest = mutableListOf<TextRun>()
    var found = false
    for (run in this) {
        when {
            found -> rest += run
            run === head -> {
                found = true
                val after = run.text.substring(tab + 1)
                if (after.isNotEmpty()) rest += run.copy(text = after)
            }
        }
    }
    return candidate to rest
}

private fun String.isListMarker(): Boolean {
    val text = trim()
    if (text.isEmpty() || text.length > 5) return false
    if (text.length == 1 && (text[0] in MARKER_GLYPHS || text == "o")) return true
    return text.dropLast(1).all { it.isDigit() } && text.last() in ".)"
}

private const val MARKER_GLYPHS = "•·●▪‣⁃◦§-"

/** Blank paragraphs at either end are packaging, not content. */
internal fun List<DocBlock>.trimBlankEdges(): List<DocBlock> {
    var start = 0
    var end = size
    fun blank(block: DocBlock) = block is DocBlock.Text && block.isBlank
    while (start < end && blank(this[start])) start++
    while (end > start && blank(this[end - 1])) end--
    return subList(start, end).toList()
}
