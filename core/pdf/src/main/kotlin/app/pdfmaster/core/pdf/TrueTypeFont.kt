package app.pdfmaster.core.pdf

/**
 * Just enough of the TrueType format to embed a font in a PDF, and to embed only
 * the part of it the document actually uses.
 *
 * A PDF that draws text has to carry the font with it or the text is not text —
 * it is a request that the reader's machine happen to own the same typeface. So
 * the font goes in the file. Shipping a whole face is 250KB a time and there may
 * be four of them, which would undo the file-size work this app is built around;
 * a document that uses sixty characters needs sixty glyphs, and [subset] builds
 * a font containing exactly those.
 *
 * Glyphs are renumbered rather than left sparse. Keeping the original numbering
 * would be simpler, but `loca` and `hmtx` must then still be sized for every
 * glyph in the original face, which costs more than the outlines that were
 * dropped. Renumbering means the composite glyphs — an "é" is a reference to an
 * "e" plus a reference to an accent — have to be rewritten too, which is what
 * [collectComponents] and [rewriteComposite] are for.
 */
internal class TrueTypeFont private constructor(
    private val data: ByteArray,
    private val tables: Map<String, Table>,
    val unitsPerEm: Int,
    val numGlyphs: Int,
    private val indexToLocFormat: Int,
    private val numberOfHMetrics: Int,
    private val cmap: Map<Int, Int>,
    val ascender: Int,
    val descender: Int,
    val capHeight: Int,
    val italicAngle: Int,
    val isFixedPitch: Boolean,
    val bounds: IntArray,
) {

    class Table(val offset: Int, val length: Int)

    /** The glyph this font uses for a character, or 0 — .notdef — if it has none. */
    fun glyphFor(codePoint: Int): Int = cmap[codePoint] ?: 0

    fun hasGlyphFor(codePoint: Int): Boolean = (cmap[codePoint] ?: 0) != 0

    /** Advance width in 1000ths of an em, which is the unit PDF text uses. */
    fun advanceWidth(glyph: Int): Int {
        val hmtx = tables["hmtx"] ?: return DEFAULT_WIDTH
        val index = glyph.coerceAtMost(numberOfHMetrics - 1).coerceAtLeast(0)
        val at = hmtx.offset + index * 4
        if (at + 2 > data.size) return DEFAULT_WIDTH
        val raw = u16(at)
        return raw * 1000 / unitsPerEm.coerceAtLeast(1)
    }

    // ---- subsetting ---------------------------------------------------------

    /**
     * A font containing only [glyphs], plus everything those glyphs are built
     * from. Returns the new font and the old-to-new glyph mapping the text must
     * be written with.
     */
    fun subset(glyphs: Set<Int>): Subset {
        val loca = readLoca() ?: return Subset(data, (0 until numGlyphs).associateWith { it })

        // Glyph 0 is .notdef and must stay glyph 0 in any valid font.
        val keep = sortedSetOf(0)
        val queue = ArrayDeque(glyphs.filter { it in 0 until numGlyphs })
        while (queue.isNotEmpty()) {
            val glyph = queue.removeFirst()
            if (!keep.add(glyph)) continue
            collectComponents(glyph, loca).forEach { if (it !in keep) queue.addLast(it) }
        }

        val oldToNew = keep.withIndex().associate { (index, old) -> old to index }
        val newCount = keep.size

        // glyf and loca, in the new numbering.
        val glyf = tables["glyf"]
        val glyphData = ArrayList<ByteArray>(newCount)
        for (old in keep) {
            val start = loca[old]
            val end = loca[old + 1]
            var outline = if (glyf == null || end <= start || glyf.offset + end > data.size) {
                ByteArray(0)
            } else {
                data.copyOfRange(glyf.offset + start, glyf.offset + end)
            }
            if (outline.size >= 10 && readInt16(outline, 0) < 0) {
                outline = rewriteComposite(outline, oldToNew)
            }
            // Every glyph must start on an even offset for the short loca format.
            if (outline.size % 2 == 1) outline = outline + byteArrayOf(0)
            glyphData += outline
        }

        val glyfBytes = glyphData.fold(ByteArray(0)) { acc, bytes -> acc + bytes }
        val locaBytes = ByteArray((newCount + 1) * 4)
        var running = 0
        for ((index, bytes) in glyphData.withIndex()) {
            writeInt32(locaBytes, index * 4, running)
            running += bytes.size
        }
        writeInt32(locaBytes, newCount * 4, running)

        // hmtx: one full metric per glyph, so numberOfHMetrics equals the count.
        val hmtxBytes = ByteArray(newCount * 4)
        for ((old, new) in oldToNew) {
            val source = tables["hmtx"]
            if (source != null) {
                val index = old.coerceAtMost(numberOfHMetrics - 1).coerceAtLeast(0)
                val at = source.offset + index * 4
                if (at + 4 <= data.size) {
                    writeInt16(hmtxBytes, new * 4, u16(at))
                    writeInt16(hmtxBytes, new * 4 + 2, u16(at + 2))
                }
            }
        }

        val head = tables["head"]?.let { data.copyOfRange(it.offset, it.offset + it.length) }
            ?: return Subset(data, (0 until numGlyphs).associateWith { it })
        writeInt32(head, 8, 0) // checkSumAdjustment: recomputing it is pointless here
        writeInt16(head, 50, 1) // indexToLocFormat: long, which is what loca above is

        val hhea = tables["hhea"]?.let { data.copyOfRange(it.offset, it.offset + it.length) }
            ?: ByteArray(36)
        writeInt16(hhea, 34, newCount)

        val maxp = tables["maxp"]?.let { data.copyOfRange(it.offset, it.offset + it.length) }
            ?: ByteArray(6)
        if (maxp.size >= 6) writeInt16(maxp, 4, newCount)

        val parts = linkedMapOf(
            "head" to head,
            "hhea" to hhea,
            "maxp" to maxp,
            "hmtx" to hmtxBytes,
            "loca" to locaBytes,
            "glyf" to glyfBytes,
        )
        // Hinting programs are small and keep the glyphs looking right at
        // screen sizes, so they come along when the face has them.
        for (name in listOf("cvt ", "fpgm", "prep")) {
            tables[name]?.let { parts[name] = data.copyOfRange(it.offset, it.offset + it.length) }
        }

        return Subset(assemble(parts), oldToNew)
    }

    class Subset(val bytes: ByteArray, val oldToNewGlyph: Map<Int, Int>)

    /** The glyph indices a composite glyph refers to; empty for a simple one. */
    private fun collectComponents(glyph: Int, loca: IntArray): List<Int> {
        val glyf = tables["glyf"] ?: return emptyList()
        if (glyph + 1 >= loca.size) return emptyList()
        val start = glyf.offset + loca[glyph]
        val end = glyf.offset + loca[glyph + 1]
        if (end - start < 10 || end > data.size) return emptyList()
        if (readInt16(data, start) >= 0) return emptyList()

        val components = mutableListOf<Int>()
        var at = start + 10
        while (at + 4 <= end) {
            val flags = u16(at)
            components += u16(at + 2)
            at += 4
            at += if (flags and ARG_1_AND_2_ARE_WORDS != 0) 4 else 2
            at += when {
                flags and WE_HAVE_A_TWO_BY_TWO != 0 -> 8
                flags and WE_HAVE_AN_X_AND_Y_SCALE != 0 -> 4
                flags and WE_HAVE_A_SCALE != 0 -> 2
                else -> 0
            }
            if (flags and MORE_COMPONENTS == 0) break
        }
        return components
    }

    /** The same composite glyph with its component numbers moved to the new scheme. */
    private fun rewriteComposite(outline: ByteArray, oldToNew: Map<Int, Int>): ByteArray {
        val out = outline.copyOf()
        var at = 10
        while (at + 4 <= out.size) {
            val flags = u16(out, at)
            val component = u16(out, at + 2)
            writeInt16(out, at + 2, oldToNew[component] ?: 0)
            at += 4
            at += if (flags and ARG_1_AND_2_ARE_WORDS != 0) 4 else 2
            at += when {
                flags and WE_HAVE_A_TWO_BY_TWO != 0 -> 8
                flags and WE_HAVE_AN_X_AND_Y_SCALE != 0 -> 4
                flags and WE_HAVE_A_SCALE != 0 -> 2
                else -> 0
            }
            if (flags and MORE_COMPONENTS == 0) break
        }
        return out
    }

    /** Packs tables back into a font file: header, directory, then the data. */
    private fun assemble(parts: Map<String, ByteArray>): ByteArray {
        val count = parts.size
        val searchRange = highestPowerOfTwo(count) * 16
        val headerSize = 12 + count * 16
        val padded = parts.mapValues { (_, bytes) ->
            if (bytes.size % 4 == 0) bytes else bytes + ByteArray(4 - bytes.size % 4)
        }

        val total = headerSize + padded.values.sumOf { it.size }
        val out = ByteArray(total)
        writeInt32(out, 0, 0x00010000)
        writeInt16(out, 4, count)
        writeInt16(out, 6, searchRange)
        writeInt16(out, 8, log2(count))
        writeInt16(out, 10, count * 16 - searchRange)

        var directory = 12
        var offset = headerSize
        // The directory is sorted by tag; some readers rely on it.
        for (name in padded.keys.sorted()) {
            val bytes = padded.getValue(name)
            val actual = parts.getValue(name).size
            for (i in 0 until 4) out[directory + i] = name[i].code.toByte()
            writeInt32(out, directory + 4, checksum(bytes))
            writeInt32(out, directory + 8, offset)
            writeInt32(out, directory + 12, actual)
            System.arraycopy(bytes, 0, out, offset, bytes.size)
            offset += bytes.size
            directory += 16
        }
        return out
    }

    private fun readLoca(): IntArray? {
        val loca = tables["loca"] ?: return null
        val out = IntArray(numGlyphs + 1)
        for (i in 0..numGlyphs) {
            out[i] = if (indexToLocFormat == 0) {
                val at = loca.offset + i * 2
                if (at + 2 > data.size) 0 else u16(at) * 2
            } else {
                val at = loca.offset + i * 4
                if (at + 4 > data.size) 0 else u32(at)
            }
        }
        return out
    }

    private fun u16(at: Int) = u16(data, at)
    private fun u32(at: Int): Int {
        if (at + 4 > data.size) return 0
        return ((data[at].toInt() and 0xFF) shl 24) or ((data[at + 1].toInt() and 0xFF) shl 16) or
            ((data[at + 2].toInt() and 0xFF) shl 8) or (data[at + 3].toInt() and 0xFF)
    }

    companion object {
        private const val DEFAULT_WIDTH = 500
        private const val ARG_1_AND_2_ARE_WORDS = 0x0001
        private const val WE_HAVE_A_SCALE = 0x0008
        private const val MORE_COMPONENTS = 0x0020
        private const val WE_HAVE_AN_X_AND_Y_SCALE = 0x0040
        private const val WE_HAVE_A_TWO_BY_TWO = 0x0080

        fun parse(data: ByteArray): TrueTypeFont? {
            if (data.size < 12) return null
            var base = 0
            // A .ttc holds several faces; the first one will do.
            if (data[0] == 't'.code.toByte() && data[1] == 't'.code.toByte() &&
                data[2] == 'c'.code.toByte() && data[3] == 'f'.code.toByte()
            ) {
                base = readInt32(data, 12)
            }

            val tableCount = u16(data, base + 4)
            if (tableCount <= 0 || tableCount > 512) return null

            val tables = mutableMapOf<String, Table>()
            for (i in 0 until tableCount) {
                val entry = base + 12 + i * 16
                if (entry + 16 > data.size) break
                val tag = String(data, entry, 4, Charsets.ISO_8859_1)
                val offset = readInt32(data, entry + 8)
                val length = readInt32(data, entry + 12)
                if (offset >= 0 && length >= 0 && offset + length <= data.size) {
                    tables[tag] = Table(offset, length)
                }
            }

            val head = tables["head"] ?: return null
            val unitsPerEm = u16(data, head.offset + 18).let { if (it == 0) 1000 else it }
            val indexToLocFormat = readInt16(data, head.offset + 50)
            val bounds = intArrayOf(
                readInt16(data, head.offset + 36) * 1000 / unitsPerEm,
                readInt16(data, head.offset + 38) * 1000 / unitsPerEm,
                readInt16(data, head.offset + 40) * 1000 / unitsPerEm,
                readInt16(data, head.offset + 42) * 1000 / unitsPerEm,
            )

            val maxp = tables["maxp"] ?: return null
            val numGlyphs = u16(data, maxp.offset + 4)

            val hhea = tables["hhea"]
            val numberOfHMetrics = hhea?.let { u16(data, it.offset + 34) } ?: 1
            val ascender = hhea?.let { readInt16(data, it.offset + 4) * 1000 / unitsPerEm } ?: 750
            val descender = hhea?.let { readInt16(data, it.offset + 6) * 1000 / unitsPerEm } ?: -250

            val os2 = tables["OS/2"]
            val capHeight = os2?.takeIf { it.length >= 90 }
                ?.let { readInt16(data, it.offset + 88) * 1000 / unitsPerEm }
                ?.takeIf { it > 0 } ?: (ascender * 7 / 10)

            val post = tables["post"]
            val italicAngle = post?.let { readInt32(data, it.offset + 4) shr 16 } ?: 0
            val isFixedPitch = post?.let { readInt32(data, it.offset + 12) != 0 } ?: false

            return TrueTypeFont(
                data = data,
                tables = tables,
                unitsPerEm = unitsPerEm,
                numGlyphs = numGlyphs,
                indexToLocFormat = indexToLocFormat,
                numberOfHMetrics = numberOfHMetrics.coerceAtLeast(1),
                cmap = tables["cmap"]?.let { readCmap(data, it.offset) }.orEmpty(),
                ascender = ascender,
                descender = descender,
                capHeight = capHeight,
                italicAngle = italicAngle,
                isFixedPitch = isFixedPitch,
                bounds = bounds,
            )
        }

        /**
         * Unicode to glyph. Subtables are ranked rather than taken in order:
         * a font often carries a Mac-Roman table alongside a Unicode one, and
         * picking the wrong one silently maps most of the alphabet to nothing.
         */
        private fun readCmap(data: ByteArray, base: Int): Map<Int, Int> {
            val subtableCount = u16(data, base + 2)
            var best = -1
            var bestScore = -1
            for (i in 0 until subtableCount) {
                val entry = base + 4 + i * 8
                if (entry + 8 > data.size) break
                val platform = u16(data, entry)
                val encoding = u16(data, entry + 2)
                val offset = readInt32(data, entry + 4)
                val score = when {
                    platform == 3 && encoding == 10 -> 5 // Windows, full Unicode
                    platform == 0 && encoding >= 4 -> 4
                    platform == 3 && encoding == 1 -> 3 // Windows, BMP
                    platform == 0 -> 2
                    platform == 1 && encoding == 0 -> 1 // Mac Roman, last resort
                    else -> 0
                }
                if (score > bestScore && base + offset < data.size) {
                    bestScore = score
                    best = base + offset
                }
            }
            if (best < 0) return emptyMap()

            return when (u16(data, best)) {
                0 -> (0 until 256).associateWith { code ->
                    if (best + 6 + code < data.size) data[best + 6 + code].toInt() and 0xFF else 0
                }.filterValues { it != 0 }
                4 -> readCmapFormat4(data, best)
                6 -> {
                    val first = u16(data, best + 6)
                    val count = u16(data, best + 8)
                    (0 until count).associate { (first + it) to u16(data, best + 10 + it * 2) }
                        .filterValues { it != 0 }
                }
                12 -> readCmapFormat12(data, best)
                else -> emptyMap()
            }
        }

        private fun readCmapFormat4(data: ByteArray, at: Int): Map<Int, Int> {
            val segCountX2 = u16(data, at + 6)
            val segCount = segCountX2 / 2
            val endAt = at + 14
            val startAt = endAt + segCountX2 + 2
            val deltaAt = startAt + segCountX2
            val rangeAt = deltaAt + segCountX2

            val out = HashMap<Int, Int>(segCount * 8)
            for (segment in 0 until segCount) {
                val end = u16(data, endAt + segment * 2)
                val start = u16(data, startAt + segment * 2)
                if (start > end || start == 0xFFFF) continue
                val delta = u16(data, deltaAt + segment * 2)
                val rangeOffset = u16(data, rangeAt + segment * 2)
                for (code in start..end) {
                    val glyph = if (rangeOffset == 0) {
                        (code + delta) and 0xFFFF
                    } else {
                        val glyphAt = rangeAt + segment * 2 + rangeOffset + (code - start) * 2
                        if (glyphAt + 2 > data.size) 0
                        else u16(data, glyphAt).let { if (it == 0) 0 else (it + delta) and 0xFFFF }
                    }
                    if (glyph != 0) out[code] = glyph
                }
            }
            return out
        }

        private fun readCmapFormat12(data: ByteArray, at: Int): Map<Int, Int> {
            val groups = readInt32(data, at + 12)
            val out = HashMap<Int, Int>(groups * 4)
            for (i in 0 until groups.coerceAtMost(200_000)) {
                val entry = at + 16 + i * 12
                if (entry + 12 > data.size) break
                val start = readInt32(data, entry)
                val end = readInt32(data, entry + 4)
                val startGlyph = readInt32(data, entry + 8)
                if (start < 0 || end < start || end - start > 0x10FFFF) continue
                for (code in start..end) out[code] = startGlyph + (code - start)
            }
            return out
        }

        private fun checksum(bytes: ByteArray): Int {
            var sum = 0
            var i = 0
            while (i + 4 <= bytes.size) {
                sum += readInt32(bytes, i)
                i += 4
            }
            return sum
        }

        private fun highestPowerOfTwo(value: Int): Int {
            var result = 1
            while (result * 2 <= value) result *= 2
            return result
        }

        private fun log2(value: Int): Int {
            var result = 0
            var current = highestPowerOfTwo(value)
            while (current > 1) {
                current /= 2
                result++
            }
            return result
        }

        internal fun u16(data: ByteArray, at: Int): Int {
            if (at < 0 || at + 2 > data.size) return 0
            return ((data[at].toInt() and 0xFF) shl 8) or (data[at + 1].toInt() and 0xFF)
        }

        internal fun readInt16(data: ByteArray, at: Int): Int {
            val value = u16(data, at)
            return if (value >= 0x8000) value - 0x10000 else value
        }

        internal fun readInt32(data: ByteArray, at: Int): Int {
            if (at < 0 || at + 4 > data.size) return 0
            return ((data[at].toInt() and 0xFF) shl 24) or ((data[at + 1].toInt() and 0xFF) shl 16) or
                ((data[at + 2].toInt() and 0xFF) shl 8) or (data[at + 3].toInt() and 0xFF)
        }

        internal fun writeInt16(data: ByteArray, at: Int, value: Int) {
            if (at < 0 || at + 2 > data.size) return
            data[at] = ((value shr 8) and 0xFF).toByte()
            data[at + 1] = (value and 0xFF).toByte()
        }

        internal fun writeInt32(data: ByteArray, at: Int, value: Int) {
            if (at < 0 || at + 4 > data.size) return
            data[at] = ((value shr 24) and 0xFF).toByte()
            data[at + 1] = ((value shr 16) and 0xFF).toByte()
            data[at + 2] = ((value shr 8) and 0xFF).toByte()
            data[at + 3] = (value and 0xFF).toByte()
        }
    }
}
