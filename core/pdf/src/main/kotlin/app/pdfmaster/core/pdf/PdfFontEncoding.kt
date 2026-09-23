package app.pdfmaster.core.pdf

/**
 * How one font in a PDF turns the bytes of a string into characters.
 *
 * There is no single answer, which is why this class exists. A PDF string is a
 * sequence of *codes*, and what a code means is whatever the font says: it may
 * be an index into a named encoding, an index that encoding then overrides for
 * particular slots, or — in a composite font — a two-byte glyph number with no
 * inherent meaning at all. The only thing that reliably says what a code *reads*
 * as is the optional ToUnicode map, so that is consulted first and everything
 * else is a fallback in decreasing order of confidence.
 *
 * When nothing can say what a code means, it decodes to nothing rather than to a
 * guess. Text this app cannot vouch for should not end up in someone's document.
 */
internal class PdfFontEncoding(
    val singleByte: Boolean,
    private val toUnicode: Map<Int, String>,
    private val differences: Map<Int, String>,
    private val baseEncoding: String?,
    private val widths: Map<Int, Float>,
    private val defaultWidth: Float,
    val bold: Boolean,
    val italic: Boolean,
) {

    /** Splits a string into codes, which are one byte wide or two. */
    fun codes(bytes: ByteArray): List<Int> {
        if (singleByte) return bytes.map { it.toInt() and 0xFF }
        val out = ArrayList<Int>(bytes.size / 2)
        var i = 0
        while (i + 1 < bytes.size) {
            out += ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (i < bytes.size) out += bytes[i].toInt() and 0xFF
        return out
    }

    fun width(code: Int): Float = widths[code] ?: defaultWidth

    fun decode(bytes: ByteArray): String = units(bytes).joinToString("")

    /**
     * What each code reads as, kept apart rather than run together.
     *
     * The boundaries matter for Indic scripts: one glyph standing for "त्र"
     * maps to three characters, while a reph standing on its own maps to two.
     * Joined into a string those are indistinguishable, and the difference is
     * the only thing that says whether "र्" belongs before the syllable or
     * inside it — see [ScriptText].
     */
    fun units(bytes: ByteArray): List<String> {
        val out = ArrayList<String>()
        for (code in codes(bytes)) {
            val mapped = toUnicode[code]
            if (mapped != null) {
                out += mapped
                continue
            }

            val glyphName = differences[code]
            if (glyphName != null) {
                val fromName = unicodeForGlyphName(glyphName)
                if (fromName != null) {
                    out += fromName
                    continue
                }
            }

            val fromEncoding = when (baseEncoding) {
                "MacRomanEncoding" -> MAC_ROMAN[code]
                "WinAnsiEncoding" -> winAnsi(code)
                else -> if (singleByte) winAnsi(code) else null
            }
            // Nothing added otherwise: a composite font with no ToUnicode
            // cannot be read, and a guess would be worse than a gap.
            if (fromEncoding != null) out += fromEncoding
        }
        return out
    }

    companion object {

        fun from(graph: PdfObjectGraph, font: PdfDictionary): PdfFontEncoding {
            val subtype = graph.name(font["Subtype"])
            val baseFont = graph.name(font["BaseFont"]).orEmpty()
            val composite = subtype == "Type0"

            val descendant = graph.array(font["DescendantFonts"])
                ?.firstNotNullOfOrNull { graph.dictionary(it) }
            val metrics = descendant ?: font

            val encodingName = graph.name(font["Encoding"])
            val encodingDictionary = graph.dictionary(font["Encoding"])
            val differences = encodingDictionary?.let { readDifferences(graph, it) }.orEmpty()
            val base = graph.name(encodingDictionary?.get("BaseEncoding")) ?: encodingName

            val toUnicode = (graph.resolve(font["ToUnicode"]) as? PdfStreamObject)
                ?.let { runCatching { parseCMap(graph.decoded(it)) }.getOrNull() }
                .orEmpty()

            // A two-byte encoding is the Identity CMaps and, in practice, any
            // named CMap: none of the one-byte ones appear on a Type0 font.
            val singleByte = !composite

            val descriptor = graph.dictionary(metrics["FontDescriptor"])
            val flags = graph.number(descriptor?.get("Flags"))?.toInt() ?: 0
            val italicAngle = graph.number(descriptor?.get("ItalicAngle")) ?: 0.0
            val weight = graph.number(descriptor?.get("StemV")) ?: 0.0

            return PdfFontEncoding(
                singleByte = singleByte,
                toUnicode = toUnicode,
                differences = differences,
                baseEncoding = base,
                widths = if (composite) compositeWidths(graph, metrics) else simpleWidths(graph, font),
                defaultWidth = if (composite) {
                    (graph.number(metrics["DW"]) ?: 1000.0).toFloat()
                } else {
                    graph.number(descriptor?.get("MissingWidth"))?.toFloat() ?: 500f
                },
                bold = baseFont.contains("Bold", true) || (flags and (1 shl 18)) != 0 || weight >= 120,
                italic = baseFont.contains("Italic", true) || baseFont.contains("Oblique", true) ||
                    (flags and (1 shl 6)) != 0 || italicAngle != 0.0,
            )
        }

        private fun readDifferences(graph: PdfObjectGraph, encoding: PdfDictionary): Map<Int, String> {
            val items = graph.array(encoding["Differences"]) ?: return emptyMap()
            val out = HashMap<Int, String>()
            var code = 0
            for (item in items) {
                when (val resolved = graph.resolve(item)) {
                    is PdfNumber -> code = resolved.int
                    is PdfNameObject -> out[code++] = resolved.name
                    else -> Unit
                }
            }
            return out
        }

        private fun simpleWidths(graph: PdfObjectGraph, font: PdfDictionary): Map<Int, Float> {
            val first = graph.number(font["FirstChar"])?.toInt() ?: return emptyMap()
            val widths = graph.array(font["Widths"]) ?: return emptyMap()
            val out = HashMap<Int, Float>(widths.size)
            widths.forEachIndexed { index, value ->
                graph.number(value)?.let { out[first + index] = it.toFloat() }
            }
            return out
        }

        /** /W is `[ cid [w w w] ]` and `[ first last w ]` mixed in one array. */
        private fun compositeWidths(graph: PdfObjectGraph, font: PdfDictionary): Map<Int, Float> {
            val items = graph.array(font["W"]) ?: return emptyMap()
            val out = HashMap<Int, Float>()
            var index = 0
            while (index < items.size) {
                val first = graph.number(items[index])?.toInt() ?: break
                val next = items.getOrNull(index + 1)
                when (val resolved = graph.resolve(next)) {
                    is PdfArrayObject -> {
                        resolved.items.forEachIndexed { offset, width ->
                            graph.number(width)?.let { out[first + offset] = it.toFloat() }
                        }
                        index += 2
                    }
                    is PdfNumber -> {
                        val last = resolved.int
                        val width = graph.number(items.getOrNull(index + 2))?.toFloat()
                        if (width != null && last >= first && last - first < 65_536) {
                            for (cid in first..last) out[cid] = width
                        }
                        index += 3
                    }
                    else -> break
                }
            }
            return out
        }

        /**
         * A ToUnicode CMap: `beginbfchar` lists single codes, `beginbfrange`
         * lists spans. Destinations are UTF-16BE, and may be several characters
         * long — a ligature maps one code to "fi".
         */
        private fun String.withoutSpaces(): String = filterNot { it.isWhitespace() }

        private fun String.hex(): Int? = withoutSpaces().toIntOrNull(16)

        internal fun parseCMap(bytes: ByteArray): Map<Int, String> {
            val text = String(bytes, Charsets.ISO_8859_1)
            val out = HashMap<Int, String>()

            for (block in BF_CHAR.findAll(text)) {
                val entries = HEX_PAIR.findAll(block.groupValues[1])
                for (entry in entries) {
                    val code = entry.groupValues[1].hex() ?: continue
                    out[code] = utf16(entry.groupValues[2].withoutSpaces())
                }
            }

            for (block in BF_RANGE.findAll(text)) {
                for (line in RANGE_TO_HEX.findAll(block.groupValues[1])) {
                    val low = line.groupValues[1].hex() ?: continue
                    val high = line.groupValues[2].hex() ?: continue
                    val start = line.groupValues[3].withoutSpaces()
                    if (high < low || high - low > 65_535) continue
                    val base = start.takeLast(4).toIntOrNull(16) ?: continue
                    val prefix = start.dropLast(4)
                    for (offset in 0..(high - low)) {
                        out[low + offset] = utf16(prefix + String.format(java.util.Locale.US, "%04X", base + offset))
                    }
                }
                for (line in RANGE_TO_ARRAY.findAll(block.groupValues[1])) {
                    val low = line.groupValues[1].hex() ?: continue
                    val destinations = HEX.findAll(line.groupValues[3]).toList()
                    destinations.forEachIndexed { offset, match ->
                        out[low + offset] = utf16(match.groupValues[1].withoutSpaces())
                    }
                }
            }
            return out
        }

        private fun utf16(hex: String): String {
            if (hex.length < 4) return hex.toIntOrNull(16)?.toChar()?.toString().orEmpty()
            val out = StringBuilder()
            var i = 0
            while (i + 4 <= hex.length) {
                hex.substring(i, i + 4).toIntOrNull(16)?.let { out.append(it.toChar()) }
                i += 4
            }
            return out.toString()
        }

        private fun winAnsi(code: Int): String? = when {
            code in 32..126 -> code.toChar().toString()
            code in CP1252_HIGH.indices && code >= 0x80 && code <= 0x9F ->
                CP1252_HIGH[code - 0x80].takeIf { it != ' ' }?.toString()
            code in 0xA0..0xFF -> code.toChar().toString()
            else -> null
        }

        /**
         * Glyph names as they appear in a /Differences array. The `uniXXXX` and
         * `uXXXX` forms cover everything the table does not.
         */
        private fun unicodeForGlyphName(name: String): String? {
            AGL[name]?.let { return it }
            if (name.startsWith("uni") && name.length >= 7) {
                return name.substring(3, 7).toIntOrNull(16)?.toChar()?.toString()
            }
            if (name.startsWith("u") && name.length in 5..7) {
                return name.substring(1).toIntOrNull(16)?.let { code ->
                    if (code in 0..0x10FFFF) String(Character.toChars(code)) else null
                }
            }
            // "g12" or "cid5" name a glyph by number and say nothing about text.
            if (name.length == 1) return name
            return null
        }

        private val BF_CHAR = Regex("beginbfchar(.*?)endbfchar", RegexOption.DOT_MATCHES_ALL)
        private val BF_RANGE = Regex("beginbfrange(.*?)endbfrange", RegexOption.DOT_MATCHES_ALL)
        // A destination may be several characters — a ligature, or a Devanagari
        // consonant with its virama — and writers put spaces between them
        // inside the angle brackets: <0938 094d>. Missing one of those does not
        // lose one character, it shifts every code after it in the block, which
        // turns a whole page of Hindi into a different, plausible-looking, and
        // entirely wrong page of Hindi.
        private val HEX_PAIR = Regex("<([0-9A-Fa-f\\s]+)>\\s*<([0-9A-Fa-f\\s]*)>")
        private val HEX = Regex("<([0-9A-Fa-f\\s]*)>")
        private val RANGE_TO_HEX =
            Regex("<([0-9A-Fa-f\\s]+)>\\s*<([0-9A-Fa-f\\s]+)>\\s*<([0-9A-Fa-f\\s]+)>")
        private val RANGE_TO_ARRAY =
            Regex("<([0-9A-Fa-f\\s]+)>\\s*<([0-9A-Fa-f\\s]+)>\\s*\\[([^\\]]*)\\]")

        /** Windows-1252's replacements for the C1 control range. */
        private val CP1252_HIGH = charArrayOf(
            '€', ' ', '‚', 'ƒ', '„', '…', '†', '‡',
            'ˆ', '‰', 'Š', '‹', 'Œ', ' ', 'Ž', ' ',
            ' ', '‘', '’', '“', '”', '•', '–', '—',
            '˜', '™', 'š', '›', 'œ', ' ', 'ž', 'Ÿ',
        )

        private val MAC_ROMAN: Map<Int, String> = buildMap {
            for (code in 32..126) put(code, code.toChar().toString())
            val high =
                "ÄÅÇÉÑÖÜáàâäãåçéèêëíìîïñóòôöõúùûü†°¢£§•¶ß®©™´¨≠ÆØ∞±≤≥¥µ∂∑∏π∫ªºΩæø" +
                    "¿¡¬√ƒ≈∆«»… ÀÃÕŒœ–—“”‘’÷◊ÿŸ⁄€‹›ﬁﬂ‡·‚„‰ÂÊÁËÈÍÎÏÌÓÔÒÚÛÙıˆ˜¯˘˙˚¸˝˛ˇ"
            high.forEachIndexed { index, character -> put(128 + index, character.toString()) }
        }

        private val AGL: Map<String, String> = buildMap {
            put("space", " "); put("exclam", "!"); put("quotedbl", "\""); put("numbersign", "#")
            put("dollar", "$"); put("percent", "%"); put("ampersand", "&"); put("quotesingle", "'")
            put("parenleft", "("); put("parenright", ")"); put("asterisk", "*"); put("plus", "+")
            put("comma", ","); put("hyphen", "-"); put("period", "."); put("slash", "/")
            put("zero", "0"); put("one", "1"); put("two", "2"); put("three", "3"); put("four", "4")
            put("five", "5"); put("six", "6"); put("seven", "7"); put("eight", "8"); put("nine", "9")
            put("colon", ":"); put("semicolon", ";"); put("less", "<"); put("equal", "=")
            put("greater", ">"); put("question", "?"); put("at", "@")
            put("bracketleft", "["); put("backslash", "\\"); put("bracketright", "]")
            put("asciicircum", "^"); put("underscore", "_"); put("grave", "`")
            put("braceleft", "{"); put("bar", "|"); put("braceright", "}"); put("asciitilde", "~")
            for (letter in 'A'..'Z') put(letter.toString(), letter.toString())
            for (letter in 'a'..'z') put(letter.toString(), letter.toString())
            put("quoteleft", "‘"); put("quoteright", "’")
            put("quotedblleft", "“"); put("quotedblright", "”")
            put("quotesinglbase", "‚"); put("quotedblbase", "„")
            put("endash", "–"); put("emdash", "—"); put("bullet", "•")
            put("ellipsis", "…"); put("dagger", "†"); put("daggerdbl", "‡")
            put("perthousand", "‰"); put("guilsinglleft", "‹"); put("guilsinglright", "›")
            put("fi", "ﬁ"); put("fl", "ﬂ"); put("ff", "ff"); put("ffi", "ffi"); put("ffl", "ffl")
            put("nbspace", " "); put("currency", "¤"); put("sterling", "£"); put("yen", "¥")
            put("Euro", "€"); put("euro", "€"); put("section", "§"); put("paragraph", "¶")
            put("copyright", "©"); put("registered", "®"); put("trademark", "™")
            put("degree", "°"); put("plusminus", "±"); put("multiply", "×"); put("divide", "÷")
            put("germandbls", "ß"); put("adieresis", "ä"); put("odieresis", "ö"); put("udieresis", "ü")
            put("Adieresis", "Ä"); put("Odieresis", "Ö"); put("Udieresis", "Ü")
            put("aacute", "á"); put("eacute", "é"); put("iacute", "í"); put("oacute", "ó")
            put("uacute", "ú"); put("agrave", "à"); put("egrave", "è"); put("igrave", "ì")
            put("ograve", "ò"); put("ugrave", "ù"); put("acircumflex", "â"); put("ecircumflex", "ê")
            put("icircumflex", "î"); put("ocircumflex", "ô"); put("ucircumflex", "û")
            put("ccedilla", "ç"); put("Ccedilla", "Ç"); put("ntilde", "ñ"); put("Ntilde", "Ñ")
            put("atilde", "ã"); put("otilde", "õ"); put("aring", "å"); put("Aring", "Å")
            put("ae", "æ"); put("AE", "Æ"); put("oslash", "ø"); put("Oslash", "Ø")
            put("questiondown", "¿"); put("exclamdown", "¡")
            put("guillemotleft", "«"); put("guillemotright", "»")
        }
    }
}
