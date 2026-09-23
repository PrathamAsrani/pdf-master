package app.pdfmaster.core.pdf

import java.util.Locale

/**
* One TrueType face on its way into a PDF: it remembers the glyphs it was asked
* to draw, subsets itself to exactly those, and writes itself out as a
* composite (Type0) font with Identity-H encoding.
*
* Identity-H means the text in the content stream is glyph numbers, which
* sidesteps every legacy single-byte encoding and lets one face serve any
* script it covers. The ToUnicode map is what keeps that text copyable —
* without it a reader shows the page perfectly and yields nonsense when you
* select it.
*
* Shared by the Word converter, which lays out whole documents, and the editor,
* which stamps a line of text onto a page someone else wrote.
*/
internal class PdfEmbeddedFont(val font: TrueTypeFont, val resourceName: String) {

    private val usedGlyphs = sortedSetOf(0)
    private val unicodeByGlyph = HashMap<Int, Int>()

    val isUsed: Boolean get() = usedGlyphs.size > 1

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

    fun subset(): TrueTypeFont.Subset = font.subset(usedGlyphs)

    /** The text as glyph numbers in the subsetted font's numbering. */
    fun hex(text: String, oldToNew: Map<Int, Int>): String = buildString {
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            val glyph = font.glyphFor(codePoint)
            append(String.format(Locale.US, "%04X", oldToNew[glyph] ?: 0))
            index += Character.charCount(codePoint)
        }
    }

    /** How wide [text] is at one point, in text-space units. */
    fun widthAtOnePoint(text: String): Float {
        var width = 0
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            width += font.advanceWidth(glyph(codePoint))
            index += Character.charCount(codePoint)
        }
        return width / 1000f
    }

    fun unicodeFor(glyph: Int): Int? = unicodeByGlyph[glyph]

    /** Writes the font, its descendant, descriptor, file and ToUnicode map. */
    fun write(writer: PdfObjectWriter, number: Int, subset: TrueTypeFont.Subset) {
        val descendant = writer.allocate()
        val descriptor = writer.allocate()
        val fontFile = writer.allocate()
        val toUnicode = writer.allocate()

        val name = "${subsetTag(resourceName)}+PdfMasterText"

        writer.writeObject(
            number,
            "<< /Type /Font /Subtype /Type0 /BaseFont /${pdfName(name)} /Encoding /Identity-H " +
            "/DescendantFonts [$descendant 0 R] /ToUnicode $toUnicode 0 R >>",
        )

        val widths = subset.oldToNewGlyph.entries
        .filter { it.value != 0 }
        .sortedBy { it.value }
        .joinToString(" ") { "${it.value} [${font.advanceWidth(it.key)}]" }

        writer.writeObject(
            descendant,
            "<< /Type /Font /Subtype /CIDFontType2 /BaseFont /${pdfName(name)} " +
            "/CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> " +
            "/FontDescriptor $descriptor 0 R /DW 1000 /W [$widths] /CIDToGIDMap /Identity >>",
        )

        val flags = (if (font.isFixedPitch) 1 else 0) or 4 or (if (font.italicAngle != 0) 64 else 32)
        writer.writeObject(
            descriptor,
            "<< /Type /FontDescriptor /FontName /${pdfName(name)} /Flags $flags " +
            "/FontBBox [${font.bounds.joinToString(" ")}] " +
            "/ItalicAngle ${font.italicAngle} /Ascent ${font.ascender} " +
            "/Descent ${font.descender} /CapHeight ${font.capHeight} " +
            "/StemV 80 /FontFile2 $fontFile 0 R >>",
        )

        writer.writeStream(fontFile, "/Length1 ${subset.bytes.size}", subset.bytes, compress = true)
        writer.writeStream(
            toUnicode,
            "",
            toUnicodeCMap(subset).toByteArray(Charsets.ISO_8859_1),
            compress = true,
        )
    }

    private fun toUnicodeCMap(subset: TrueTypeFont.Subset): String {
        val mappings = subset.oldToNewGlyph.entries
        .mapNotNull { (old, new) -> unicodeFor(old)?.let { new to it } }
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
                    append(String.format(Locale.US, "<%04X> <", cid))
                    if (Character.charCount(codePoint) == 2) {
                        val chars = Character.toChars(codePoint)
                        append(String.format(Locale.US, "%04X%04X", chars[0].code, chars[1].code))
                    } else {
                        append(String.format(Locale.US, "%04X", codePoint))
                    }
                    append(">\n")
                }
                append("endbfchar\n")
            }
            append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n")
        }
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
}

/**
 * A picture on its way onto a page: JPEG colour, and the transparency that
 * JPEG cannot carry.
 *
 * [alpha] is one byte per pixel, row by row from the top. A signature or a
 * logo stamped onto a page is mostly transparent, and flattening it onto white
 * would put a white card over whatever it was placed on.
 */
class PdfImage(
    val jpeg: ByteArray,
    val widthPx: Int,
    val heightPx: Int,
    val alpha: ByteArray? = null,
)

/**
 * A picture as a PDF image XObject. The colour bytes go in as they are —
 * DCTDecode is a PDF filter, so a reader already knows how to decode them, and
 * re-compressing would only lose quality. Transparency rides alongside as a
 * soft mask, which is how a PDF says a pixel is only partly there.
 */
internal fun writeImageXObject(writer: PdfObjectWriter, number: Int, image: PdfImage) {
    val size = if (image.widthPx > 0 && image.heightPx > 0) {
        image.widthPx to image.heightPx
    } else {
        jpegSize(image.jpeg)
    }

    val mask = image.alpha?.takeIf { it.size == size.first * size.second }?.let { alpha ->
        val maskNumber = writer.allocate()
        writer.writeStream(
            maskNumber,
            "/Type /XObject /Subtype /Image /Width ${size.first} /Height ${size.second} " +
                "/ColorSpace /DeviceGray /BitsPerComponent 8",
            alpha,
            compress = true,
        )
        maskNumber
    }

    writer.writeStream(
        number,
        "/Type /XObject /Subtype /Image /Width ${size.first} /Height ${size.second} " +
            "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode" +
            (mask?.let { " /SMask $it 0 R" } ?: ""),
        image.jpeg,
        compress = false,
    )
}

/** A JPEG's pixel size, read from its SOF marker. */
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
