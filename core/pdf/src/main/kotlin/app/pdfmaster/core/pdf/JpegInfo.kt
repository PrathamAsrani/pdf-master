package app.pdfmaster.core.pdf

/**
 * What a JPEG says about itself in its headers, read without decoding a pixel.
 *
 * This is how pictures go into a PDF without losing anything. PDF's DCTDecode
 * filter *is* JPEG, so a photo's own bytes can be the image — img2pdf's whole
 * reason to exist, and the reason its output is the same size as its input.
 * Decoding to pixels and compressing again costs quality every time and, at any
 * setting that keeps the quality, makes the file bigger.
 *
 * The bytes can only be copied through when a PDF reader will draw them the way
 * a photo viewer would, which is what [embeddable] decides. Pure Kotlin so the
 * rules are tested on the JVM against hand-built headers.
 */
internal data class JpegInfo(
    val width: Int,
    val height: Int,
    val components: Int,
    val precision: Int,
    /** The SOF marker: C0 baseline, C1 extended, C2 progressive, others rare. */
    val frameMarker: Int,
    /** EXIF orientation, 1 to 8; 1 when the file has none. */
    val orientation: Int,
) {
    /**
     * Whether the file can go into a PDF unchanged.
     *
     * - 8-bit Huffman-coded frames only: baseline, extended and progressive are
     *   what every reader decodes. Arithmetic coding and 12-bit samples are legal
     *   JPEG that half the readers in the world show as a grey box.
     * - One or three components. Four is CMYK, and whether its values are
     *   inverted depends on an Adobe marker that PDF readers ignore — so the same
     *   bytes print as a photo in one reader and a negative in the next.
     * - No mirroring. A quarter turn is a transform on the page and costs
     *   nothing; the mirrored orientations (2, 4, 5, 7) come almost only from
     *   front cameras and are simpler to redraw than to express.
     */
    val embeddable: Boolean
        get() = precision == 8 &&
            frameMarker in EMBEDDABLE_FRAMES &&
            (components == 1 || components == 3) &&
            width > 0 && height > 0 &&
            orientation !in MIRRORED

    /** Clockwise quarter turns that stand the picture upright. */
    val quarterTurns: Int
        get() = when (orientation) {
            6 -> 1
            3 -> 2
            8 -> 3
            else -> 0
        }

    companion object {
        private val EMBEDDABLE_FRAMES = setOf(0xC0, 0xC1, 0xC2)
        private val MIRRORED = setOf(2, 4, 5, 7)

        /** Null when [bytes] is not a JPEG, or its frame header cannot be found. */
        fun read(bytes: ByteArray): JpegInfo? {
            if (bytes.size < 4 || bytes.u8(0) != 0xFF || bytes.u8(1) != 0xD8) return null
            var at = 2
            var orientation = 1
            while (at + 4 <= bytes.size) {
                if (bytes.u8(at) != 0xFF) return null
                val marker = bytes.u8(at + 1)
                // Fill bytes: any number of 0xFF may pad before a marker.
                if (marker == 0xFF) {
                    at++
                    continue
                }
                // Standalone markers carry no length.
                if (marker == 0x01 || marker in 0xD0..0xD8) {
                    at += 2
                    continue
                }
                val length = bytes.u16be(at + 2)
                if (length < 2 || at + 2 + length > bytes.size) return null
                val payload = at + 4
                when {
                    marker == 0xE1 -> orientation = exifOrientation(bytes, payload, length - 2) ?: orientation
                    isFrameMarker(marker) -> {
                        if (length < 8) return null
                        return JpegInfo(
                            precision = bytes.u8(payload),
                            height = bytes.u16be(payload + 1),
                            width = bytes.u16be(payload + 3),
                            components = bytes.u8(payload + 5),
                            frameMarker = marker,
                            orientation = orientation,
                        )
                    }
                    // Start of scan before any frame: not a file we understand.
                    marker == 0xDA || marker == 0xD9 -> return null
                }
                at += 2 + length
            }
            return null
        }

        /** C0–CF are frames except C4 (Huffman tables), C8 (reserved) and CC (arithmetic tables). */
        private fun isFrameMarker(marker: Int) =
            marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC

        /**
         * The orientation tag from an APP1 Exif block: a TIFF header, then the
         * first directory's entries, of which tag 0x0112 is the one wanted.
         */
        private fun exifOrientation(bytes: ByteArray, start: Int, length: Int): Int? {
            val end = start + length
            if (length < 14) return null
            val signature = String(bytes, start, 6, Charsets.ISO_8859_1)
            if (signature != "Exif\u0000\u0000") return null
            val tiff = start + 6
            val little = when (String(bytes, tiff, 2, Charsets.ISO_8859_1)) {
                "II" -> true
                "MM" -> false
                else -> return null
            }
            fun u16(at: Int): Int? = if (at + 2 > end) null else if (little) {
                bytes.u8(at) or (bytes.u8(at + 1) shl 8)
            } else {
                (bytes.u8(at) shl 8) or bytes.u8(at + 1)
            }
            fun u32(at: Int): Long? = if (at + 4 > end) null else if (little) {
                bytes.u8(at).toLong() or (bytes.u8(at + 1).toLong() shl 8) or
                    (bytes.u8(at + 2).toLong() shl 16) or (bytes.u8(at + 3).toLong() shl 24)
            } else {
                (bytes.u8(at).toLong() shl 24) or (bytes.u8(at + 1).toLong() shl 16) or
                    (bytes.u8(at + 2).toLong() shl 8) or bytes.u8(at + 3).toLong()
            }

            val ifdOffset = u32(tiff + 4) ?: return null
            if (ifdOffset > length) return null
            val ifd = tiff + ifdOffset.toInt()
            val count = u16(ifd) ?: return null
            for (i in 0 until count) {
                val entry = ifd + 2 + i * 12
                val tag = u16(entry) ?: return null
                if (tag == 0x0112) {
                    val value = u16(entry + 8) ?: return null
                    return value.takeIf { it in 1..8 }
                }
            }
            return null
        }
    }
}

private fun ByteArray.u8(at: Int): Int = this[at].toInt() and 0xFF
private fun ByteArray.u16be(at: Int): Int = (u8(at) shl 8) or u8(at + 1)
