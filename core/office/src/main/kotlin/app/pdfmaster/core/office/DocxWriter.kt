package app.pdfmaster.core.office

import app.pdfmaster.core.model.DocBlock
import app.pdfmaster.core.model.ParagraphStyle
import app.pdfmaster.core.model.PageSetup
import app.pdfmaster.core.model.RichDocument
import app.pdfmaster.core.model.TextAlignment
import app.pdfmaster.core.model.TextRun
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes a [RichDocument] out as a .docx.
 *
 * Same reasoning as the reader in reverse, and the same absence of a library: a
 * .docx is a zip holding a handful of XML parts, all of which are short enough
 * to build as text. What matters is that the result is a *real* Word document —
 * headings that Word's navigation pane can see, lists it can continue, images it
 * can move — rather than one long run of characters that happens to open.
 *
 * Output is always .docx and never the legacy binary .doc. Word 97 wrote .doc by
 * assembling a piece table and a set of binary property streams; nothing has
 * needed that since 2007, every version of Word since reads .docx, and writing
 * the old container would be a large amount of code in service of no reader.
 * The *reader* side still accepts .doc, which is where old files actually turn up.
 */
class DocxWriter {

    private var page: PageSetup = PageSetup()

    /** The measure, in twentieths of a point, which tab stops and tables need. */
    private val contentWidthTwips: Int get() = Math.round(page.contentWidthPt * TWIPS_PER_POINT)

    fun write(document: RichDocument, file: File) {
        file.parentFile?.mkdirs()
        file.outputStream().use { write(document, it) }
    }

    fun write(document: RichDocument, output: OutputStream) {
        page = document.page
        val imageParts = document.images.mapIndexed { index, image ->
            ImagePart(
                name = "image${index + 1}.${extensionFor(image.mimeType)}",
                relationshipId = "rId${IMAGE_REL_BASE + index}",
                bytes = image.bytes,
                widthPx = image.widthPx,
                heightPx = image.heightPx,
            )
        }

        ZipOutputStream(output).use { zip ->
            zip.put("[Content_Types].xml", contentTypes(imageParts))
            zip.put("_rels/.rels", ROOT_RELS)
            zip.put("word/styles.xml", STYLES)
            zip.put("word/numbering.xml", NUMBERING)
            zip.put("word/document.xml", documentXml(document, imageParts))
            zip.put("word/_rels/document.xml.rels", documentRels(imageParts))
            imageParts.forEach { zip.put("word/media/${it.name}", it.bytes) }
        }
    }

    // ---- the document body --------------------------------------------------

    private fun documentXml(document: RichDocument, images: List<ImagePart>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("<w:document ").append(DOCUMENT_NAMESPACES).append("><w:body>")

        // A page break belongs to the paragraph that follows it, so it is held
        // here and attached rather than emitted as a paragraph of its own —
        // otherwise every break would also insert a blank line.
        var pendingBreak = false
        for (block in document.blocks) {
            when (block) {
                is DocBlock.Text -> {
                    appendParagraph(block, pendingBreak)
                    pendingBreak = false
                }
                is DocBlock.Picture -> {
                    images.getOrNull(block.imageIndex)?.let { appendPicture(it, pendingBreak) }
                    pendingBreak = false
                }
                is DocBlock.Table -> {
                    appendTable(block)
                    pendingBreak = false
                }
                is DocBlock.Rule -> {
                    appendRule(block)
                    pendingBreak = false
                }
                DocBlock.PageBreak -> pendingBreak = true
            }
        }

        // Word will not open a document whose body ends on a table.
        if (document.blocks.lastOrNull() is DocBlock.Table) append("<w:p/>")

        append(sectionProperties())
        append("</w:body></w:document>")
    }

    private fun StringBuilder.appendParagraph(block: DocBlock.Text, pageBreakBefore: Boolean) {
        append("<w:p>")
        appendParagraphProperties(block, pageBreakBefore)
        // The marker the source drew, followed by a tab onto the text's indent —
        // which is how a person types a bullet in Word, and how the marker keeps
        // the shape and the position it had on the page.
        if (block.marker.isNotEmpty()) {
            val first = block.runs.firstOrNull { it.text.isNotBlank() }
            appendRun(
                TextRun(
                    text = block.marker + "\t",
                    sizePt = first?.sizePt ?: 0f,
                    colorRgb = first?.colorRgb ?: TextRun.NO_COLOR,
                    bold = first?.bold == true,
                ),
            )
        }
        block.runs.forEach { appendRun(it) }
        append("</w:p>")
    }

    private fun StringBuilder.appendParagraphProperties(block: DocBlock.Text, pageBreakBefore: Boolean) {
        val styleId = when (block.style) {
            ParagraphStyle.TITLE -> "Title"
            ParagraphStyle.HEADING_1 -> "Heading1"
            ParagraphStyle.HEADING_2 -> "Heading2"
            ParagraphStyle.HEADING_3 -> "Heading3"
            ParagraphStyle.QUOTE -> "Quote"
            ParagraphStyle.BULLET, ParagraphStyle.NUMBERED -> "ListParagraph"
            ParagraphStyle.BODY -> null
        }
        // A measured indent is preferred to a level: it is where the source put
        // the text, and a level is only ever an approximation of that. The
        // level's 0.25" step is the fallback for a list that arrived with no
        // measurement, which is every list read out of a .docx.
        val measuredIndent = Math.round(block.indentPt * TWIPS_PER_POINT)
        val levelIndent = if (block.style.isList) (block.indent + 1) * LIST_INDENT_TWIPS else 0
        val indent = if (measuredIndent > 0) measuredIndent else levelIndent
        val hanging = when {
            block.hangingIndentPt > 0f -> Math.round(block.hangingIndentPt * TWIPS_PER_POINT)
            block.style.isList && measuredIndent == 0 -> LIST_INDENT_TWIPS
            else -> 0
        }.coerceAtMost(indent)
        val before = Math.round(block.spaceBeforePt * TWIPS_PER_POINT)
        val after = Math.round(block.spaceAfterPt * TWIPS_PER_POINT)
        val drawsOwnMarker = block.marker.isNotEmpty()

        if (styleId == null && indent == 0 && !pageBreakBefore && !block.hasRightTab &&
            block.alignment == TextAlignment.START && before == 0 && after == 0 &&
            !drawsOwnMarker
        ) return

        append("<w:pPr>")
        if (pageBreakBefore) append("""<w:pageBreakBefore/>""")
        if (styleId != null) append("""<w:pStyle w:val="$styleId"/>""")
        // A real Word list when the source had one, so Word draws the marker,
        // keeps it out of the text and can continue or renumber the list.
        //
        // Not when the source is a page, though. A page records the marker it
        // actually drew — "o" at the second level, a hand-typed "3." — and
        // Word's numbering would replace those with the shapes and numbers *it*
        // would have chosen. Where the marker is known it is written literally
        // and only the indent comes from the list.
        if (block.style.isList && !drawsOwnMarker) {
            val numId = if (block.style == ParagraphStyle.NUMBERED) NUMBERED_NUM_ID else BULLET_NUM_ID
            append("<w:numPr>")
            append("""<w:ilvl w:val="${block.indent.coerceIn(0, MAX_LIST_LEVEL)}"/>""")
            append("""<w:numId w:val="$numId"/>""")
            append("</w:numPr>")
        }
        // The tab stop the marker's tab lands on, i.e. where the text starts.
        if (drawsOwnMarker && hanging > 0) {
            append("""<w:tabs><w:tab w:val="left" w:pos="$indent"/></w:tabs>""")
        }
        // A right tab stop at the measure's edge is what holds a date against
        // the right margin; spaces would drift the moment anything reflows.
        if (block.hasRightTab) {
            append("""<w:tabs><w:tab w:val="right" w:pos="$contentWidthTwips"/></w:tabs>""")
        }
        if (before > 0 || after > 0) {
            append("""<w:spacing w:before="$before" w:after="$after"/>""")
        }
        if (indent > 0) {
            if (hanging > 0) {
                append("""<w:ind w:left="$indent" w:hanging="$hanging"/>""")
            } else {
                append("""<w:ind w:left="$indent"/>""")
            }
        }
        when (block.alignment) {
            TextAlignment.CENTER -> append("""<w:jc w:val="center"/>""")
            TextAlignment.END -> append("""<w:jc w:val="right"/>""")
            TextAlignment.START -> Unit
        }
        append("</w:pPr>")
    }

    /**
     * A horizontal rule.
     *
     * Word has no line object. What looks like one is an empty paragraph
     * carrying a bottom border, which is the same thing Word itself inserts, and
     * it is how the coloured rules under a résumé's section headings survive.
     */
    private fun StringBuilder.appendRule(rule: DocBlock.Rule) {
        val eighths = (rule.thicknessPt * 8f).toInt().coerceIn(2, 48)
        val colour = if (rule.colorRgb == TextRun.NO_COLOR) "auto" else hex(rule.colorRgb)
        append("<w:p><w:pPr>")
        // No space of its own: the paragraph below carries the gap the page had,
        // and adding more here would push everything down a little at every rule.
        append("""<w:spacing w:before="0" w:after="0" w:line="120" w:lineRule="exact"/>""")
        // A border is as wide as its paragraph, so a rule that stopped short of
        // the margin is reproduced by indenting the paragraph rather than by
        // drawing a full-width line and hoping nobody looks.
        val short = (1f - rule.widthFraction.coerceIn(0.1f, 1f))
        if (short > 0.02f) {
            append("""<w:ind w:right="${Math.round(contentWidthTwips * short)}"/>""")
        }
        append("<w:pBdr>")
        append("""<w:bottom w:val="single" w:sz="$eighths" w:space="1" w:color="$colour"/>""")
        append("</w:pBdr>")
        append("""<w:rPr><w:sz w:val="4"/></w:rPr>""")
        append("</w:pPr></w:p>")
    }

    private fun StringBuilder.appendRun(run: TextRun) {
        if (run.text.isEmpty()) return
        append("<w:r>")

        val halfPoints = if (run.sizePt > 0f) Math.round(run.sizePt * 2f) else 0
        val hasProperties = run.bold || run.italic || run.underline ||
            halfPoints > 0 || run.colorRgb != TextRun.NO_COLOR
        if (hasProperties) {
            append("<w:rPr>")
            if (run.bold) append("<w:b/>")
            if (run.italic) append("<w:i/>")
            if (run.underline) append("""<w:u w:val="single"/>""")
            if (run.colorRgb != TextRun.NO_COLOR) {
                append("""<w:color w:val="${hex(run.colorRgb)}"/>""")
            }
            // Word measures type in half-points, and sets szCs for complex
            // scripts separately — omit it and mixed text changes size mid-line.
            if (halfPoints > 0) {
                append("""<w:sz w:val="$halfPoints"/><w:szCs w:val="$halfPoints"/>""")
            }
            append("</w:rPr>")
        }

        // Newlines stay breaks and tabs stay tabs; neither survives inside w:t.
        var first = true
        for (line in run.text.split('\n')) {
            if (!first) append("<w:br/>")
            first = false
            var firstPart = true
            for (part in line.split('\t')) {
                if (!firstPart) append("<w:tab/>")
                firstPart = false
                if (part.isNotEmpty()) {
                    append("""<w:t xml:space="preserve">""").append(part.escapeXml()).append("</w:t>")
                }
            }
        }
        append("</w:r>")
    }

    private fun hex(rgb: Int): String =
        String.format(java.util.Locale.US, "%06X", rgb and 0xFFFFFF)

    private fun StringBuilder.appendTable(block: DocBlock.Table) {
        val columns = block.columnCount
        if (columns == 0) return
        val measure = contentWidthTwips
        val columnWidth = measure / columns

        append("<w:tbl><w:tblPr>")
        append("""<w:tblW w:w="$measure" w:type="dxa"/>""")
        append("<w:tblBorders>")
        for (side in listOf("top", "left", "bottom", "right", "insideH", "insideV")) {
            append("""<w:$side w:val="single" w:sz="4" w:color="A9B4C4"/>""")
        }
        append("</w:tblBorders></w:tblPr><w:tblGrid>")
        repeat(columns) { append("""<w:gridCol w:w="$columnWidth"/>""") }
        append("</w:tblGrid>")

        for (row in block.rows) {
            append("<w:tr>")
            for (column in 0 until columns) {
                append("""<w:tc><w:tcPr><w:tcW w:w="$columnWidth" w:type="dxa"/></w:tcPr><w:p>""")
                row.getOrNull(column)?.forEach { appendRun(it) }
                append("</w:p></w:tc>")
            }
            append("</w:tr>")
        }
        append("</w:tbl>")
    }

    private fun StringBuilder.appendPicture(image: ImagePart, pageBreakBefore: Boolean) {
        val (widthEmu, heightEmu) = image.sizeEmu()
        append("<w:p>")
        if (pageBreakBefore) append("""<w:pPr><w:pageBreakBefore/></w:pPr>""")
        append("<w:r><w:drawing>")
        append("""<wp:inline distT="0" distB="0" distL="0" distR="0">""")
        append("""<wp:extent cx="$widthEmu" cy="$heightEmu"/>""")
        append("""<wp:docPr id="${image.relationshipId.filter { it.isDigit() }}" name="${image.name}"/>""")
        append("<a:graphic ").append(DRAWING_NAMESPACE_A).append(">")
        append("""<a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture">""")
        append("<pic:pic ").append(DRAWING_NAMESPACE_PIC).append(">")
        append("""<pic:nvPicPr><pic:cNvPr id="0" name="${image.name}"/><pic:cNvPicPr/></pic:nvPicPr>""")
        append("""<pic:blipFill><a:blip r:embed="${image.relationshipId}"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>""")
        append("<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/>")
        append("""<a:ext cx="$widthEmu" cy="$heightEmu"/></a:xfrm>""")
        append("""<a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr>""")
        append("</pic:pic></a:graphicData></a:graphic></wp:inline>")
        append("</w:drawing></w:r></w:p>")
    }

    // ---- the container parts ------------------------------------------------

    /** The sheet the source used, not a fixed A4: Letter is 51pt shorter. */
    private fun sectionProperties(): String {
        fun twips(points: Float) = Math.round(points * TWIPS_PER_POINT)
        val orientation = if (page.isLandscape) """ w:orient="landscape"""" else ""
        return """<w:sectPr><w:pgSz w:w="${twips(page.widthPt)}" w:h="${twips(page.heightPt)}"$orientation/>""" +
            """<w:pgMar w:top="${twips(page.marginTopPt)}" w:right="${twips(page.marginRightPt)}" """ +
            """w:bottom="${twips(page.marginBottomPt)}" w:left="${twips(page.marginLeftPt)}" """ +
            """w:header="708" w:footer="708" w:gutter="0"/></w:sectPr>"""
    }

    private fun contentTypes(images: List<ImagePart>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""")
        append("""<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""")
        append("""<Default Extension="xml" ContentType="application/xml"/>""")
        images.map { it.name.substringAfterLast('.') }.distinct().forEach { extension ->
            append("""<Default Extension="$extension" ContentType="image/${if (extension == "jpg") "jpeg" else extension}"/>""")
        }
        append("""<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>""")
        append("""<Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>""")
        append("""<Override PartName="/word/numbering.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml"/>""")
        append("</Types>")
    }

    private fun documentRels(images: List<ImagePart>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
        append("""<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>""")
        append("""<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering" Target="numbering.xml"/>""")
        images.forEach {
            append("""<Relationship Id="${it.relationshipId}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/${it.name}"/>""")
        }
        append("</Relationships>")
    }

    private fun extensionFor(mimeType: String): String = when (mimeType.lowercase()) {
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/bmp" -> "bmp"
        "image/webp" -> "webp"
        else -> "jpg"
    }

    private fun ZipOutputStream.put(name: String, text: String) = put(name, text.toByteArray(Charsets.UTF_8))

    private fun ZipOutputStream.put(name: String, bytes: ByteArray) {
        putNextEntry(ZipEntry(name))
        write(bytes)
        closeEntry()
    }

    private data class ImagePart(
        val name: String,
        val relationshipId: String,
        val bytes: ByteArray,
        val widthPx: Int,
        val heightPx: Int,
    ) {
        /**
         * Word measures in EMU, 914400 to the inch. An image whose pixel size we
         * never learned is assumed to fill the text column, which is what a
         * scanned page is; one we did measure keeps its shape and is shrunk only
         * if it would run off the page.
         */
        fun sizeEmu(): Pair<Long, Long> {
            if (widthPx <= 0 || heightPx <= 0) {
                return CONTENT_WIDTH_EMU to (CONTENT_WIDTH_EMU * 297 / 210)
            }
            val naturalWidth = widthPx.toLong() * EMU_PER_INCH / ASSUMED_DPI
            val naturalHeight = heightPx.toLong() * EMU_PER_INCH / ASSUMED_DPI
            if (naturalWidth <= CONTENT_WIDTH_EMU) return naturalWidth to naturalHeight
            return CONTENT_WIDTH_EMU to (naturalHeight * CONTENT_WIDTH_EMU / naturalWidth)
        }
    }

    private companion object {
        const val EMU_PER_INCH = 914_400L
        const val ASSUMED_DPI = 96L

        /** A4 minus one-inch margins, in twentieths of a point. */
        const val TWIPS_PER_POINT = 20f
        const val CONTENT_WIDTH_TWIPS = 9026
        const val CONTENT_WIDTH_EMU = 5_734_050L
        const val LIST_INDENT_TWIPS = 360
        const val IMAGE_REL_BASE = 10

        /** The two lists defined in numbering.xml, referenced by every list paragraph. */
        const val BULLET_NUM_ID = 1
        const val NUMBERED_NUM_ID = 2
        const val MAX_LIST_LEVEL = 8

        /**
         * One bulleted list and one numbered list, nine levels each.
         *
         * Word will not draw a marker for a paragraph that only carries the List
         * Paragraph *style* — the marker comes from a numbering definition, and
         * without this part every bullet in a converted document silently
         * disappears while the indent stays behind.
         */
        val NUMBERING: String = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<w:numbering xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">""")

            fun levels(bulleted: Boolean) {
                for (level in 0..MAX_LIST_LEVEL) {
                    val indent = (level + 1) * LIST_INDENT_TWIPS
                    append("""<w:lvl w:ilvl="$level">""")
                    append("""<w:start w:val="1"/>""")
                    if (bulleted) {
                        // Level 0 is a filled bullet, level 1 hollow, then a
                        // square — the sequence Word itself uses, and all three
                        // are in every font, unlike Wingdings' private glyphs.
                        val glyph = when (level % 3) {
                            0 -> "\u2022"
                            1 -> "\u25E6"
                            else -> "\u25AA"
                        }
                        append("""<w:numFmt w:val="bullet"/>""")
                        append("""<w:lvlText w:val="$glyph"/>""")
                    } else {
                        append("""<w:numFmt w:val="decimal"/>""")
                        append("""<w:lvlText w:val="%${level + 1}."/>""")
                    }
                    append("""<w:lvlJc w:val="left"/>""")
                    append("""<w:pPr><w:ind w:left="$indent" w:hanging="$LIST_INDENT_TWIPS"/></w:pPr>""")
                    append("</w:lvl>")
                }
            }

            append("""<w:abstractNum w:abstractNumId="0"><w:multiLevelType w:val="hybridMultilevel"/>""")
            levels(bulleted = true)
            append("</w:abstractNum>")
            append("""<w:abstractNum w:abstractNumId="1"><w:multiLevelType w:val="hybridMultilevel"/>""")
            levels(bulleted = false)
            append("</w:abstractNum>")
            append("""<w:num w:numId="$BULLET_NUM_ID"><w:abstractNumId w:val="0"/></w:num>""")
            append("""<w:num w:numId="$NUMBERED_NUM_ID"><w:abstractNumId w:val="1"/></w:num>""")
            append("</w:numbering>")
        }

        const val DOCUMENT_NAMESPACES =
            """xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" """ +
                """xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" """ +
                """xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing" """ +
                """xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" """ +
                """xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture""""

        const val DRAWING_NAMESPACE_A = """xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main""""
        const val DRAWING_NAMESPACE_PIC = """xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture""""

        const val ROOT_RELS =
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
                """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
                """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>""" +
                """</Relationships>"""


        /**
         * Enough of a stylesheet that headings are real headings. Without these
         * definitions Word shows the text but the navigation pane stays empty,
         * and the document reads as unstructured.
         */
        val STYLES: String = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">""")
            append("""<w:docDefaults><w:rPrDefault><w:rPr>""")
            append("""<w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:cs="Calibri"/>""")
            append("""<w:sz w:val="22"/></w:rPr></w:rPrDefault></w:docDefaults>""")
            append("""<w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style>""")

            data class Heading(val id: String, val name: String, val outline: Int, val halfPoints: Int)
            val headings = listOf(
                Heading("Title", "Title", 0, 56),
                Heading("Heading1", "heading 1", 0, 32),
                Heading("Heading2", "heading 2", 1, 26),
                Heading("Heading3", "heading 3", 2, 24),
            )
            for (heading in headings) {
                append("""<w:style w:type="paragraph" w:styleId="${heading.id}">""")
                append("""<w:name w:val="${heading.name}"/><w:basedOn w:val="Normal"/>""")
                append("""<w:pPr><w:keepNext/><w:spacing w:before="240" w:after="120"/>""")
                append("""<w:outlineLvl w:val="${heading.outline}"/></w:pPr>""")
                append("""<w:rPr><w:b/><w:color w:val="1F3864"/><w:sz w:val="${heading.halfPoints}"/></w:rPr>""")
                append("</w:style>")
            }
            append("""<w:style w:type="paragraph" w:styleId="ListParagraph"><w:name w:val="List Paragraph"/>""")
            append("""<w:basedOn w:val="Normal"/><w:pPr><w:spacing w:after="0"/></w:pPr></w:style>""")
            append("""<w:style w:type="paragraph" w:styleId="Quote"><w:name w:val="Quote"/>""")
            append("""<w:basedOn w:val="Normal"/><w:pPr><w:ind w:left="720" w:right="720"/></w:pPr>""")
            append("""<w:rPr><w:i/></w:rPr></w:style>""")
            append("</w:styles>")
        }
    }
}

/**
 * XML escaping, plus the removal of characters XML 1.0 cannot represent at all.
 * PDF text extraction turns up control bytes fairly often, and a single one of
 * them makes Word refuse the whole file as corrupt.
 */
internal fun String.escapeXml(): String = buildString(length) {
    for (character in this@escapeXml) {
        when {
            character == '&' -> append("&amp;")
            character == '<' -> append("&lt;")
            character == '>' -> append("&gt;")
            character == '"' -> append("&quot;")
            character == '\t' -> append(character)
            character.code < 0x20 -> Unit
            character.code in 0xD800..0xDFFF -> Unit
            character.code == 0xFFFE || character.code == 0xFFFF -> Unit
            else -> append(character)
        }
    }
}
