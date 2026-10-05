package app.pdfmaster.core.pdf

import kotlin.math.roundToInt

/**
 * Finds the pictures a PDF carries and hands each one back as it was put in.
 *
 * Modelled on poppler's `pdfimages -j`, which is what the field treats as the
 * reference: a JPEG in the file comes out as that JPEG, byte for byte — not
 * rendered, not recompressed, not resized. Anything stored as raw pixels is
 * decoded here and handed on to be encoded once.
 *
 * What it looks through, because pictures are not only on the page itself:
 * each page's `/XObject` resources, Form XObjects inside those (a logo placed
 * by a template is usually one), and tiling patterns that paint with an image.
 * An image used on forty pages is one picture, not forty — they are told apart
 * by object number, the same key the page walk uses and for the same reason.
 *
 * What it leaves out, and says so ([ImageRef.readable] false):
 * JPEG 2000, JBIG2 and CCITT fax data, which need decoders this app does not
 * carry — [PdfImageMode.PAGES] draws those pages perfectly well instead; colour
 * spaces nobody photographs in (Lab, Separation, DeviceN); and raw images too
 * big to hold in memory. Stencil masks are not pictures and are skipped
 * silently, as are slivers under [MIN_SIDE] pixels — spacers and rules drawn
 * as images, which is what makes `pdfimages` output a folder of noise.
 *
 * Pure Kotlin, no Android types, so every decoder is tested on the JVM.
 */
class PdfImageExtractor private constructor(private val graph: PdfObjectGraph) {

    enum class Encoding {
        /** The picture is a JPEG in the file. */
        JPEG,

        /** Raw samples, decoded here. */
        PIXELS,

        /** A format or colour space this app cannot decode. */
        UNSUPPORTED,

        /** Raw samples too large to hold in memory at once. */
        TOO_LARGE,
    }

    data class ImageRef(
        val objectNumber: Int,
        /** Zero-based page the picture first appears on. */
        val pageIndex: Int,
        val width: Int,
        val height: Int,
        val encoding: Encoding,
    ) {
        val readable: Boolean get() = encoding == Encoding.JPEG || encoding == Encoding.PIXELS
    }

    /** A soft mask: one alpha byte per pixel, 255 opaque. */
    class Mask(val width: Int, val height: Int, val alpha: ByteArray)

    sealed interface ExtractedImage {
        /**
         * The JPEG exactly as stored. [needsRedraw] when it cannot stand as a
         * picture on its own — it has a mask that decides which of its pixels
         * are seen, or it is CMYK, which photo viewers and PDF readers disagree
         * about — and must be decoded, fixed and encoded again.
         */
        class Jpeg(val bytes: ByteArray, val mask: Mask?, val cmyk: Boolean) : ExtractedImage {
            val needsRedraw: Boolean get() = mask != null || cmyk
        }

        /** Opaque pixels, 0xAARRGGBB with AA = FF, already laid on white. */
        class Pixels(val width: Int, val height: Int, val argb: IntArray) : ExtractedImage
    }

    sealed interface OpenResult {
        class Opened(val extractor: PdfImageExtractor) : OpenResult

        /** Needs a password, or the one given was wrong. */
        data object NeedsPassword : OpenResult

        /** Certificate security, which a password cannot open. */
        data object Unsupported : OpenResult
    }

    val pageCount: Int = graph.pages().size

    /** Every picture in the document, in the order a reader meets them. */
    fun images(): List<ImageRef> {
        val found = LinkedHashMap<Int, ImageRef>()
        val visited = HashSet<Int>()
        graph.pages().forEachIndexed { pageIndex, page ->
            collect(graph.dictionary(page["Resources"]), pageIndex, found, visited, depth = 0)
        }
        return found.values.toList()
    }

    /** The picture [ref] points at, or null if it has gone unreadable since it was listed. */
    fun read(ref: ImageRef): ExtractedImage? {
        if (!ref.readable) return null
        val stream = graph.object_(ref.objectNumber) as? PdfStreamObject ?: return null
        return runCatching {
            val data = graph.decoded(stream)
            val dictionary = stream.dictionary
            when (ref.encoding) {
                Encoding.JPEG -> ExtractedImage.Jpeg(
                    bytes = data,
                    mask = mask(dictionary),
                    cmyk = components(graph.resolve(dictionary["ColorSpace"])) == 4 ||
                        JpegInfo.read(data)?.components == 4,
                )
                else -> decodePixels(dictionary, data, ref.width, ref.height)
            }
        }.getOrNull()
    }

    private fun collect(
        resources: PdfDictionary?,
        pageIndex: Int,
        found: MutableMap<Int, ImageRef>,
        visited: MutableSet<Int>,
        depth: Int,
    ) {
        if (resources == null || depth > MAX_NESTING) return
        val holders = listOfNotNull(
            graph.dictionary(resources["XObject"]),
            graph.dictionary(resources["Pattern"]),
        )
        for (holder in holders) {
            for (value in holder.entries.values) {
                val number = (value as? PdfReference)?.number ?: continue
                if (number in found || !visited.add(number)) continue
                val stream = graph.object_(number) as? PdfStreamObject ?: continue
                val dictionary = stream.dictionary
                when (graph.name(dictionary["Subtype"])) {
                    "Image" -> describe(number, pageIndex, dictionary)?.let { found[number] = it }
                    // A form, or a tiling pattern: both have resources of their own.
                    else -> collect(graph.dictionary(dictionary["Resources"]), pageIndex, found, visited, depth + 1)
                }
            }
        }
    }

    private fun describe(number: Int, pageIndex: Int, dictionary: PdfDictionary): ImageRef? {
        // A stencil mask paints the current colour through a shape. It is how
        // a PDF draws a glyph or an icon, not a picture anyone wants back.
        if ((graph.resolve(dictionary["ImageMask"]) as? PdfBoolean)?.value == true) return null
        val width = graph.number(dictionary["Width"])?.toInt() ?: return null
        val height = graph.number(dictionary["Height"])?.toInt() ?: return null
        if (width < MIN_SIDE || height < MIN_SIDE) return null

        val encoding = when (filters(dictionary).lastOrNull()) {
            "DCTDecode", "DCT" -> Encoding.JPEG
            "JPXDecode", "JBIG2Decode", "CCITTFaxDecode", "CCF" -> Encoding.UNSUPPORTED
            else -> when {
                colourModel(graph.resolve(dictionary["ColorSpace"])) == null -> Encoding.UNSUPPORTED
                bitsPerComponent(dictionary) !in SUPPORTED_BITS -> Encoding.UNSUPPORTED
                width.toLong() * height > MAX_PIXELS -> Encoding.TOO_LARGE
                else -> Encoding.PIXELS
            }
        }
        return ImageRef(number, pageIndex, width, height, encoding)
    }

    private fun filters(dictionary: PdfDictionary): List<String> =
        when (val filter = graph.resolve(dictionary["Filter"])) {
            is PdfNameObject -> listOf(filter.name)
            is PdfArrayObject -> filter.items.mapNotNull { graph.name(it) }
            else -> emptyList()
        }

    private fun bitsPerComponent(dictionary: PdfDictionary): Int =
        graph.number(dictionary["BitsPerComponent"])?.toInt() ?: 8

    // ---- Colour ---------------------------------------------------------

    /** How one pixel's components become a colour. */
    private sealed interface ColourModel {
        val components: Int

        data object Gray : ColourModel { override val components = 1 }
        data object Rgb : ColourModel { override val components = 3 }
        data object Cmyk : ColourModel { override val components = 4 }

        /** A palette: one index per pixel, looked up in [palette] (0xRRGGBB). */
        class Indexed(val palette: IntArray) : ColourModel { override val components = 1 }
    }

    private fun components(space: PdfObject?): Int? = colourModel(space)?.let {
        if (it is ColourModel.Indexed) 1 else it.components
    }

    private fun colourModel(space: PdfObject?, depth: Int = 0): ColourModel? {
        if (depth > 4) return null
        return when (space) {
            // An image with no colour space is a mask or a JPEG that carries
            // its own; for raw samples, gray is the only sane reading.
            null -> ColourModel.Gray
            is PdfNameObject -> when (space.name) {
                "DeviceGray", "G", "CalGray" -> ColourModel.Gray
                "DeviceRGB", "RGB", "CalRGB" -> ColourModel.Rgb
                "DeviceCMYK", "CMYK" -> ColourModel.Cmyk
                else -> null
            }
            is PdfArrayObject -> {
                val family = graph.name(space.items.firstOrNull()) ?: return null
                when (family) {
                    "CalGray" -> ColourModel.Gray
                    "CalRGB" -> ColourModel.Rgb
                    // An ICC profile's component count is all that matters here:
                    // it describes the same three or four numbers more exactly.
                    "ICCBased" -> {
                        val profile = graph.resolve(space.items.getOrNull(1)) as? PdfStreamObject ?: return null
                        when (graph.number(profile.dictionary["N"])?.toInt()) {
                            1 -> ColourModel.Gray
                            3 -> ColourModel.Rgb
                            4 -> ColourModel.Cmyk
                            else -> null
                        }
                    }
                    "Indexed", "I" -> indexed(space.items, depth)
                    else -> null
                }
            }
            is PdfReference -> colourModel(graph.resolve(space), depth + 1)
            else -> null
        }
    }

    private fun indexed(items: List<PdfObject>, depth: Int): ColourModel? {
        val base = colourModel(graph.resolve(items.getOrNull(1)), depth + 1) ?: return null
        if (base is ColourModel.Indexed) return null
        val highest = graph.number(items.getOrNull(2))?.toInt() ?: return null
        val lookup = when (val table = graph.resolve(items.getOrNull(3))) {
            is PdfStringObject -> table.bytes
            is PdfStreamObject -> graph.decoded(table)
            else -> return null
        }
        val size = base.components
        val palette = IntArray(highest.coerceIn(0, 255) + 1) { index ->
            val at = index * size
            if (at + size > lookup.size) return@IntArray 0x000000
            val c = IntArray(size) { lookup[at + it].toInt() and 0xFF }
            rgbOf(base, c)
        }
        return ColourModel.Indexed(palette)
    }

    /** 8-bit components to 0xRRGGBB. */
    private fun rgbOf(model: ColourModel, c: IntArray): Int = when (model) {
        ColourModel.Gray -> (c[0] shl 16) or (c[0] shl 8) or c[0]
        ColourModel.Rgb -> (c[0] shl 16) or (c[1] shl 8) or c[2]
        // The naive conversion. Without the profile a press would use, no
        // conversion is right, and this one is never surprising.
        ColourModel.Cmyk -> {
            val k = 255 - c[3]
            val r = (255 - c[0]) * k / 255
            val g = (255 - c[1]) * k / 255
            val b = (255 - c[2]) * k / 255
            (r shl 16) or (g shl 8) or b
        }
        is ColourModel.Indexed -> model.palette.getOrElse(c[0]) { 0 }
    }

    // ---- Samples --------------------------------------------------------

    private fun decodePixels(dictionary: PdfDictionary, data: ByteArray, width: Int, height: Int): ExtractedImage.Pixels {
        val model = colourModel(graph.resolve(dictionary["ColorSpace"]))
            ?: error("Unsupported colour space")
        val bits = bitsPerComponent(dictionary)
        val components = model.components
        val samples = unpack(data, width, height, components, bits)
        val decode = graph.array(dictionary["Decode"])?.mapNotNull { graph.number(it) }
        val maxValue = (1 shl bits.coerceAtMost(8)) - 1

        val mask = mask(dictionary)
        val argb = IntArray(width * height)
        val c = IntArray(components)
        for (i in 0 until width * height) {
            for (k in 0 until components) {
                val raw = samples[i * components + k].toInt() and 0xFF
                c[k] = if (model is ColourModel.Indexed) {
                    applyDecodeIndex(raw, decode, maxValue)
                } else {
                    applyDecode(raw, k, decode, maxValue)
                }
            }
            val rgb = rgbOf(model, c)
            val alpha = mask?.let { alphaAt(it, i % width, i / width, width, height) } ?: 255
            argb[i] = onWhite(rgb, alpha)
        }
        return ExtractedImage.Pixels(width, height, argb)
    }

    /**
     * Samples at [bits] per component, rows padded to a whole byte as PDF
     * requires, spread out to one byte per component. 16-bit samples keep
     * their high byte; 1, 2 and 4 bits are scaled up to 0–255 unless the
     * model is a palette, whose indices must stay indices.
     *
     * A stream shorter than it should be is common in files written by tools
     * that stopped early; the missing samples read as 255 — white, for gray or
     * RGB — rather than failing the whole picture.
     */
    private fun unpack(data: ByteArray, width: Int, height: Int, components: Int, bits: Int): ByteArray {
        val out = ByteArray(width * height * components) { 0xFF.toByte() }
        val rowBytes = (width * components * bits + 7) / 8
        for (y in 0 until height) {
            val rowStart = y * rowBytes
            if (rowStart >= data.size) break
            for (x in 0 until width * components) {
                val value = when (bits) {
                    8 -> data.getOrNull(rowStart + x)?.toInt()?.and(0xFF) ?: break
                    16 -> data.getOrNull(rowStart + x * 2)?.toInt()?.and(0xFF) ?: break
                    else -> {
                        val bitIndex = x * bits
                        val byte = data.getOrNull(rowStart + bitIndex / 8)?.toInt()?.and(0xFF) ?: break
                        val shift = 8 - bits - (bitIndex % 8)
                        (byte shr shift) and ((1 shl bits) - 1)
                    }
                }
                out[y * width * components + x] = value.toByte()
            }
        }
        return out
    }

    /**
     * A /Decode array maps each component's range, most often `[1 0]` to
     * invert a gray scan. Absent, samples read as they are — scaled to 0–255
     * for fewer than eight bits.
     */
    private fun applyDecode(raw: Int, component: Int, decode: List<Double>?, maxValue: Int): Int {
        val lo = decode?.getOrNull(component * 2) ?: 0.0
        val hi = decode?.getOrNull(component * 2 + 1) ?: 1.0
        val unit = lo + raw.toDouble() / maxValue * (hi - lo)
        return (unit * 255).roundToInt().coerceIn(0, 255)
    }

    /** For a palette the decode array maps indices to indices, `[0 hival]` by default. */
    private fun applyDecodeIndex(raw: Int, decode: List<Double>?, maxValue: Int): Int {
        if (decode == null || decode.size < 2) return raw
        return (decode[0] + raw.toDouble() * (decode[1] - decode[0]) / maxValue).roundToInt().coerceIn(0, 255)
    }

    // ---- Masks ----------------------------------------------------------

    /**
     * The alpha that decides which pixels are seen: a soft mask (`/SMask`, a
     * gray image of its own) or an explicit mask (`/Mask` as a stencil image,
     * where a set bit means hidden). A colour-key `/Mask` array is left alone;
     * it marks a background colour, and on white that colour reads fine.
     */
    private fun mask(dictionary: PdfDictionary): Mask? {
        val soft = graph.resolve(dictionary["SMask"]) as? PdfStreamObject
        if (soft != null) return grayMask(soft, stencil = false)
        val explicit = graph.resolve(dictionary["Mask"]) as? PdfStreamObject ?: return null
        return grayMask(explicit, stencil = true)
    }

    private fun grayMask(stream: PdfStreamObject, stencil: Boolean): Mask? {
        val d = stream.dictionary
        // A mask stored as a JPEG would need a decoder here; the picture is
        // still worth having without it.
        if (filters(d).any { it == "DCTDecode" || it == "DCT" || it == "JPXDecode" }) return null
        val width = graph.number(d["Width"])?.toInt() ?: return null
        val height = graph.number(d["Height"])?.toInt() ?: return null
        if (width <= 0 || height <= 0 || width.toLong() * height > MAX_PIXELS) return null
        val bits = if (stencil) 1 else bitsPerComponent(d)
        if (bits !in SUPPORTED_BITS) return null
        val samples = unpack(graph.decoded(stream), width, height, 1, bits)
        val maxValue = (1 shl bits.coerceAtMost(8)) - 1
        val decode = graph.array(d["Decode"])?.mapNotNull { graph.number(it) }
        val alpha = ByteArray(width * height) { i ->
            val raw = samples[i].toInt() and 0xFF
            val value = if (stencil) {
                // For a stencil, sample 1 masks out under the default decode.
                val inverted = decode?.firstOrNull() == 1.0
                val hidden = (raw != 0) != inverted
                if (hidden) 0 else 255
            } else {
                applyDecode(raw, 0, decode, maxValue)
            }
            value.toByte()
        }
        return Mask(width, height, alpha)
    }

    companion object {
        /** Smaller than this on either side is a spacer or a rule, not a picture. */
        const val MIN_SIDE = 16

        /** Raw images above this are too big to hold as pixels: 25 megapixels, 100 MB. */
        const val MAX_PIXELS = 25_000_000L

        private const val MAX_NESTING = 12
        private val SUPPORTED_BITS = setOf(1, 2, 4, 8, 16)

        /**
         * Opens [pdf] for reading its pictures. An encrypted file is decrypted
         * with [password] as it is read — the empty string opens the many files
         * that are encrypted only to stop printing or copying.
         */
        fun open(pdf: ByteArray, password: String = ""): OpenResult = try {
            OpenResult.Opened(PdfImageExtractor(PdfObjectGraph.parse(pdf, password)))
        } catch (_: PdfWrongPasswordException) {
            OpenResult.NeedsPassword
        } catch (_: PdfUnsupportedEncryptionException) {
            OpenResult.Unsupported
        }

        /**
         * Scales a mask to the picture's size by nearest sample — masks are
         * often stored smaller or larger than the image they belong to.
         */
        internal fun alphaAt(mask: Mask, x: Int, y: Int, width: Int, height: Int): Int {
            val mx = (x.toLong() * mask.width / width).toInt().coerceIn(0, mask.width - 1)
            val my = (y.toLong() * mask.height / height).toInt().coerceIn(0, mask.height - 1)
            return mask.alpha[my * mask.width + mx].toInt() and 0xFF
        }

        /** A colour at [alpha] laid on white, as it would look on a page. */
        internal fun onWhite(rgb: Int, alpha: Int): Int {
            if (alpha >= 255) return (0xFF shl 24) or (rgb and 0xFFFFFF)
            fun blend(channel: Int) = (channel * alpha + 255 * (255 - alpha)) / 255
            val r = blend((rgb shr 16) and 0xFF)
            val g = blend((rgb shr 8) and 0xFF)
            val b = blend(rgb and 0xFF)
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}
