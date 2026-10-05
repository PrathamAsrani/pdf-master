package app.pdfmaster.core.office

import app.pdfmaster.core.model.Slide
import app.pdfmaster.core.model.SlideDeck
import app.pdfmaster.core.model.SlideRect
import app.pdfmaster.core.model.SlideShape
import app.pdfmaster.core.model.TextAlignment
import app.pdfmaster.core.model.TextRun
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes a [SlideDeck] as a .pptx.
 *
 * A .pptx is a zip of XML parts, and PowerPoint is stricter about which of them
 * must exist than Word is about its own: a deck with no slide master, no slide
 * layout and no theme opens as a repair prompt rather than a presentation, even
 * when every slide in it is perfectly well formed. So the master, one layout
 * and a minimal theme are always written, whether or not anything refers to
 * them.
 *
 * Every shape carries its own `a:xfrm`, so nothing depends on a placeholder
 * inherited from the layout. That is what keeps a converted slide looking like
 * the page it came from rather than like the template's idea of a slide.
 */
class PptxWriter {

    fun write(deck: SlideDeck, file: File) {
        file.outputStream().use { write(deck, it) }
    }

    fun write(deck: SlideDeck, output: OutputStream) {
        val slides = deck.slides.ifEmpty { listOf(Slide()) }
        val widthEmu = (deck.widthPt * SlideDeck.EMU_PER_POINT).toLong()
        val heightEmu = (deck.heightPt * SlideDeck.EMU_PER_POINT).toLong()

        // Which images each slide uses, so a slide is only related to its own.
        val usedBySlide = slides.map { slide ->
            slide.shapes.filterIsInstance<SlideShape.Picture>().map { it.imageIndex }.distinct()
        }

        ZipOutputStream(output).use { zip ->
            zip.put("[Content_Types].xml", contentTypes(slides.size, deck))
            zip.put("_rels/.rels", packageRels())
            zip.put("ppt/presentation.xml", presentation(slides.size, widthEmu, heightEmu))
            zip.put("ppt/_rels/presentation.xml.rels", presentationRels(slides.size))
            zip.put("ppt/presProps.xml", XML_HEADER + "<p:presentationPr xmlns:p=\"$P_NS\"/>")
            zip.put("ppt/theme/theme1.xml", theme())
            zip.put("ppt/slideMasters/slideMaster1.xml", slideMaster())
            zip.put("ppt/slideMasters/_rels/slideMaster1.xml.rels", slideMasterRels())
            zip.put("ppt/slideLayouts/slideLayout1.xml", slideLayout())
            zip.put("ppt/slideLayouts/_rels/slideLayout1.xml.rels", slideLayoutRels())

            slides.forEachIndexed { index, slide ->
                val images = usedBySlide[index]
                zip.put("ppt/slides/slide${index + 1}.xml", slideXml(slide, images, deck))
                zip.put("ppt/slides/_rels/slide${index + 1}.xml.rels", slideRels(images, deck))
            }
            deck.images.forEachIndexed { index, image ->
                zip.put("ppt/media/image${index + 1}.${image.mimeType.imageExtension()}", image.bytes)
            }
        }
    }

    // ---- the slide itself ---------------------------------------------------

    private fun slideXml(slide: Slide, images: List<Int>, deck: SlideDeck): String = buildString {
        append(XML_HEADER)
        append("<p:sld xmlns:p=\"$P_NS\" xmlns:a=\"$A_NS\" xmlns:r=\"$R_NS\"><p:cSld><p:spTree>")
        append("<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>")
        append("<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/>")
        append("<a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>")

        var id = 2
        for (shape in slide.shapes) {
            when (shape) {
                is SlideShape.Picture -> {
                    val position = images.indexOf(shape.imageIndex)
                    if (position >= 0) append(picture(id++, position, shape, deck))
                }
                is SlideShape.TextBox -> append(textBox(id++, shape, deck))
            }
        }
        append("</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>")
    }

    private fun textBox(id: Int, box: SlideShape.TextBox, deck: SlideDeck): String = buildString {
        append("<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"TextBox $id\"/>")
        append("<p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr>")
        append("<p:spPr>").append(xfrm(box.rect, deck))
        append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/></p:spPr>")
        // No insets and no autofit: the box is the size the source said it was,
        // and PowerPoint must not resize it to suit the text it holds.
        val wrap = if (box.wrap) "square" else "none"
        append("<p:txBody><a:bodyPr wrap=\"$wrap\" lIns=\"0\" tIns=\"0\" rIns=\"0\" bIns=\"0\">")
        append("<a:noAutofit/></a:bodyPr><a:lstStyle/><a:p>")
        append(paragraphProperties(box))
        if (box.isBlank) {
            append("<a:endParaRPr lang=\"en-US\"/>")
        } else {
            for (run in box.runs) append(run(run, box.sizePt))
        }
        append("</a:p></p:txBody></p:sp>")
    }

    private fun paragraphProperties(box: SlideShape.TextBox): String {
        val align = when (box.alignment) {
            TextAlignment.CENTER -> " algn=\"ctr\""
            TextAlignment.END -> " algn=\"r\""
            TextAlignment.START -> ""
        }
        val level = if (box.indent > 0) " lvl=\"${box.indent.coerceAtMost(MAX_LEVEL)}\"" else ""
        // buNone is not the default. A text box inherits the master's bullet, so
        // a line that is not a list item has to say so or it grows one.
        val bullet = if (box.bulleted) "<a:buChar char=\"$BULLET\"/>" else "<a:buNone/>"
        return "<a:pPr$align$level>$bullet</a:pPr>"
    }

    private fun run(run: TextRun, defaultSize: Float): String = buildString {
        val size = (if (run.sizePt > 0f) run.sizePt else defaultSize).takeIf { it > 0f }
        append("<a:r><a:rPr lang=\"en-US\"")
        // Hundredths of a point, which is how DrawingML states a type size.
        size?.let { append(" sz=\"${(it * 100).toInt().coerceIn(100, 400000)}\"") }
        if (run.bold) append(" b=\"1\"")
        if (run.italic) append(" i=\"1\"")
        if (run.underline) append(" u=\"sng\"")
        if (run.colorRgb != TextRun.NO_COLOR) {
            append(" dirty=\"0\"><a:solidFill><a:srgbClr val=\"")
            append("%06X".format(run.colorRgb and 0xFFFFFF))
            append("\"/></a:solidFill></a:rPr>")
        } else {
            append(" dirty=\"0\"/>")
        }
        append("<a:t>").append(run.text.xml()).append("</a:t></a:r>")
    }

    private fun picture(id: Int, position: Int, shape: SlideShape.Picture, deck: SlideDeck): String =
        buildString {
            append("<p:pic><p:nvPicPr><p:cNvPr id=\"$id\" name=\"Picture $id\"/>")
            append("<p:cNvPicPr><a:picLocks noChangeAspect=\"1\"/></p:cNvPicPr><p:nvPr/></p:nvPicPr>")
            append("<p:blipFill><a:blip r:embed=\"rId${position + 1}\"/>")
            append("<a:stretch><a:fillRect/></a:stretch></p:blipFill>")
            append("<p:spPr>").append(xfrm(shape.rect, deck))
            append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>")
        }

    /** A shape's position and size, kept on the slide and never zero-sized. */
    private fun xfrm(rect: SlideRect, deck: SlideDeck): String {
        val x = (rect.leftPt.coerceIn(0f, deck.widthPt) * SlideDeck.EMU_PER_POINT).toLong()
        val y = (rect.topPt.coerceIn(0f, deck.heightPt) * SlideDeck.EMU_PER_POINT).toLong()
        val cx = (rect.widthPt.coerceAtLeast(1f) * SlideDeck.EMU_PER_POINT).toLong()
        val cy = (rect.heightPt.coerceAtLeast(1f) * SlideDeck.EMU_PER_POINT).toLong()
        return "<a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>"
    }

    // ---- the parts PowerPoint insists on ------------------------------------

    private fun contentTypes(slideCount: Int, deck: SlideDeck): String = buildString {
        append(XML_HEADER)
        append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
        append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
        append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
        for (extension in deck.images.map { it.mimeType.imageExtension() }.distinct()) {
            val type = if (extension == "jpg") "jpeg" else extension
            append("<Default Extension=\"$extension\" ContentType=\"image/$type\"/>")
        }
        append("<Override PartName=\"/ppt/presentation.xml\" ContentType=\"$CT_PRESENTATION\"/>")
        append("<Override PartName=\"/ppt/presProps.xml\" ContentType=\"$CT_PRES_PROPS\"/>")
        append("<Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"$CT_THEME\"/>")
        append("<Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"$CT_MASTER\"/>")
        append("<Override PartName=\"/ppt/slideLayouts/slideLayout1.xml\" ContentType=\"$CT_LAYOUT\"/>")
        for (index in 1..slideCount) {
            append("<Override PartName=\"/ppt/slides/slide$index.xml\" ContentType=\"$CT_SLIDE\"/>")
        }
        append("</Types>")
    }

    private fun packageRels(): String = XML_HEADER +
        "<Relationships xmlns=\"$PKG_REL_NS\">" +
        "<Relationship Id=\"rId1\" Type=\"$REL_OFFICE_DOCUMENT\" Target=\"ppt/presentation.xml\"/>" +
        "</Relationships>"

    private fun presentation(slideCount: Int, widthEmu: Long, heightEmu: Long): String = buildString {
        append(XML_HEADER)
        append("<p:presentation xmlns:p=\"$P_NS\" xmlns:a=\"$A_NS\" xmlns:r=\"$R_NS\">")
        append("<p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst>")
        append("<p:sldIdLst>")
        // Slide ids start at 256 by convention and must be unique in the deck.
        for (index in 1..slideCount) {
            append("<p:sldId id=\"${255 + index}\" r:id=\"rId${index + 1}\"/>")
        }
        append("</p:sldIdLst>")
        append("<p:sldSz cx=\"$widthEmu\" cy=\"$heightEmu\"/>")
        append("<p:notesSz cx=\"$heightEmu\" cy=\"$widthEmu\"/>")
        append("<p:defaultTextStyle/></p:presentation>")
    }

    private fun presentationRels(slideCount: Int): String = buildString {
        append(XML_HEADER)
        append("<Relationships xmlns=\"$PKG_REL_NS\">")
        append("<Relationship Id=\"rId1\" Type=\"$REL_MASTER\" Target=\"slideMasters/slideMaster1.xml\"/>")
        for (index in 1..slideCount) {
            append("<Relationship Id=\"rId${index + 1}\" Type=\"$REL_SLIDE\" Target=\"slides/slide$index.xml\"/>")
        }
        append("<Relationship Id=\"rId${slideCount + 2}\" Type=\"$REL_THEME\" Target=\"theme/theme1.xml\"/>")
        append("<Relationship Id=\"rId${slideCount + 3}\" Type=\"$REL_PRES_PROPS\" Target=\"presProps.xml\"/>")
        append("</Relationships>")
    }

    private fun slideRels(images: List<Int>, deck: SlideDeck): String = buildString {
        append(XML_HEADER)
        append("<Relationships xmlns=\"$PKG_REL_NS\">")
        images.forEachIndexed { position, index ->
            val extension = deck.images.getOrNull(index)?.mimeType?.imageExtension() ?: "jpg"
            append("<Relationship Id=\"rId${position + 1}\" Type=\"$REL_IMAGE\" ")
            append("Target=\"../media/image${index + 1}.$extension\"/>")
        }
        append("<Relationship Id=\"rId${images.size + 1}\" Type=\"$REL_LAYOUT\" ")
        append("Target=\"../slideLayouts/slideLayout1.xml\"/>")
        append("</Relationships>")
    }

    private fun slideMasterRels(): String = XML_HEADER +
        "<Relationships xmlns=\"$PKG_REL_NS\">" +
        "<Relationship Id=\"rId1\" Type=\"$REL_LAYOUT\" Target=\"../slideLayouts/slideLayout1.xml\"/>" +
        "<Relationship Id=\"rId2\" Type=\"$REL_THEME\" Target=\"../theme/theme1.xml\"/>" +
        "</Relationships>"

    private fun slideLayoutRels(): String = XML_HEADER +
        "<Relationships xmlns=\"$PKG_REL_NS\">" +
        "<Relationship Id=\"rId1\" Type=\"$REL_MASTER\" Target=\"../slideMasters/slideMaster1.xml\"/>" +
        "</Relationships>"

    private fun slideMaster(): String = XML_HEADER +
        "<p:sldMaster xmlns:p=\"$P_NS\" xmlns:a=\"$A_NS\" xmlns:r=\"$R_NS\"><p:cSld><p:spTree>" +
        "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>" +
        "<p:grpSpPr/></p:spTree></p:cSld>" +
        "<p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" " +
        "accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" " +
        "accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/>" +
        "<p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst>" +
        "</p:sldMaster>"

    private fun slideLayout(): String = XML_HEADER +
        "<p:sldLayout xmlns:p=\"$P_NS\" xmlns:a=\"$A_NS\" type=\"blank\" preserve=\"1\">" +
        "<p:cSld name=\"Blank\"><p:spTree>" +
        "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>" +
        "<p:grpSpPr/></p:spTree></p:cSld>" +
        "<p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>"

    /**
     * The smallest theme PowerPoint accepts. Every colour, font and effect slot
     * the schema demands is present even though nothing here uses one; leave
     * any of them out and the file opens as a repair prompt.
     */
    private fun theme(): String = buildString {
        append(XML_HEADER)
        append("<a:theme xmlns:a=\"$A_NS\" name=\"Office\"><a:themeElements>")
        append("<a:clrScheme name=\"Office\">")
        append("<a:dk1><a:sysClr val=\"windowText\" lastClr=\"000000\"/></a:dk1>")
        append("<a:lt1><a:sysClr val=\"window\" lastClr=\"FFFFFF\"/></a:lt1>")
        append("<a:dk2><a:srgbClr val=\"44546A\"/></a:dk2><a:lt2><a:srgbClr val=\"E7E6E6\"/></a:lt2>")
        append("<a:accent1><a:srgbClr val=\"4472C4\"/></a:accent1>")
        append("<a:accent2><a:srgbClr val=\"ED7D31\"/></a:accent2>")
        append("<a:accent3><a:srgbClr val=\"A5A5A5\"/></a:accent3>")
        append("<a:accent4><a:srgbClr val=\"FFC000\"/></a:accent4>")
        append("<a:accent5><a:srgbClr val=\"5B9BD5\"/></a:accent5>")
        append("<a:accent6><a:srgbClr val=\"70AD47\"/></a:accent6>")
        append("<a:hlink><a:srgbClr val=\"0563C1\"/></a:hlink>")
        append("<a:folHlink><a:srgbClr val=\"954F72\"/></a:folHlink></a:clrScheme>")
        append("<a:fontScheme name=\"Office\">")
        append("<a:majorFont><a:latin typeface=\"Calibri Light\"/><a:ea typeface=\"\"/>")
        append("<a:cs typeface=\"\"/></a:majorFont>")
        append("<a:minorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/>")
        append("<a:cs typeface=\"\"/></a:minorFont></a:fontScheme>")
        append("<a:fmtScheme name=\"Office\"><a:fillStyleLst>")
        repeat(3) { append("<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>") }
        append("</a:fillStyleLst><a:lnStyleLst>")
        repeat(3) {
            append("<a:ln w=\"6350\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>")
            append("<a:prstDash val=\"solid\"/></a:ln>")
        }
        append("</a:lnStyleLst><a:effectStyleLst>")
        repeat(3) { append("<a:effectStyle><a:effectLst/></a:effectStyle>") }
        append("</a:effectStyleLst><a:bgFillStyleLst>")
        repeat(3) { append("<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>") }
        append("</a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>")
    }

    private fun ZipOutputStream.put(name: String, text: String) =
        put(name, text.toByteArray(Charsets.UTF_8))

    private fun ZipOutputStream.put(name: String, bytes: ByteArray) {
        putNextEntry(ZipEntry(name))
        write(bytes)
        closeEntry()
    }

    private fun String.imageExtension(): String = when {
        contains("png", true) -> "png"
        contains("gif", true) -> "gif"
        else -> "jpg"
    }

    private fun String.xml(): String = buildString(length) {
        for (character in this@xml) {
            when (character) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                // Codepoints XML 1.0 cannot carry at all. Dropped rather than
                // written, because one of them makes the whole part unreadable.
                in ' '..'', '', '', in ''..'' -> Unit
                else -> append(character)
            }
        }
    }

    private companion object {
        const val XML_HEADER = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
        const val P_NS = "http://schemas.openxmlformats.org/presentationml/2006/main"
        const val A_NS = "http://schemas.openxmlformats.org/drawingml/2006/main"
        const val R_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        const val PKG_REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"

        const val REL_OFFICE_DOCUMENT = "$R_NS/officeDocument"
        const val REL_SLIDE = "$R_NS/slide"
        const val REL_MASTER = "$R_NS/slideMaster"
        const val REL_LAYOUT = "$R_NS/slideLayout"
        const val REL_THEME = "$R_NS/theme"
        const val REL_IMAGE = "$R_NS/image"
        const val REL_PRES_PROPS = "$R_NS/presProps"

        const val CT_BASE = "application/vnd.openxmlformats-officedocument"
        const val CT_PRESENTATION = "$CT_BASE.presentationml.presentation.main+xml"
        const val CT_SLIDE = "$CT_BASE.presentationml.slide+xml"
        const val CT_MASTER = "$CT_BASE.presentationml.slideMaster+xml"
        const val CT_LAYOUT = "$CT_BASE.presentationml.slideLayout+xml"
        const val CT_PRES_PROPS = "$CT_BASE.presentationml.presProps+xml"
        const val CT_THEME = "$CT_BASE.theme+xml"

        /** DrawingML takes the bullet as a character, not a style name. */
        const val BULLET = "•"
        const val MAX_LEVEL = 8
    }
}
