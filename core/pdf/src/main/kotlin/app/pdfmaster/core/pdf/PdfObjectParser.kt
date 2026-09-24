package app.pdfmaster.core.pdf

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/** The handful of things a PDF file is built out of. */
internal sealed interface PdfObject

internal data class PdfNumber(val value: Double) : PdfObject {
    val int: Int get() = value.toInt()
}

internal data class PdfNameObject(val name: String) : PdfObject
internal data class PdfStringObject(val bytes: ByteArray) : PdfObject {
    override fun equals(other: Any?) = other is PdfStringObject && bytes.contentEquals(other.bytes)
    override fun hashCode() = bytes.contentHashCode()
}

internal data class PdfBoolean(val value: Boolean) : PdfObject
internal data object PdfNull : PdfObject
internal data class PdfArrayObject(val items: List<PdfObject>) : PdfObject
internal data class PdfReference(val number: Int) : PdfObject

internal data class PdfDictionary(val entries: Map<String, PdfObject>) : PdfObject {
    operator fun get(key: String): PdfObject? = entries[key]
}

internal class PdfStreamObject(val dictionary: PdfDictionary, val raw: ByteArray) : PdfObject

/**
 * Reads the object graph of an existing PDF.
 *
 * Deliberately does *not* use the cross-reference table. A PDF is supposed to be
 * navigated by seeking to offsets the xref lists, but that table is also the
 * first thing to be wrong in a file some other tool has appended to, signed, or
 * half-repaired — and there are two incompatible kinds of it, plus object
 * streams, to support before a single word can be read. Scanning the whole file
 * for object headers instead finds everything the table would have pointed at,
 * finds it in damaged files too, and is the shorter of the two by a wide margin.
 * Objects packed inside object streams are unpacked afterwards, since those
 * never appear as headers in the file.
 */
internal class PdfObjectGraph private constructor(private val data: ByteArray) {

    private val offsets = HashMap<Int, Int>()
    private val generations = HashMap<Int, Int>()
    private val cache = HashMap<Int, PdfObject>()
    private val packed = HashMap<Int, PdfObject>()

    /** Set once the file's password is known; every loose object is decrypted as it is read. */
    private var security: PdfStandardSecurity? = null
    private var encryptDictionaryNumber: Int? = null

    /** True once a password has opened an encrypted file. */
    val encrypted: Boolean get() = security != null

    /** Every object in the file, loose or packed in an object stream. */
    val objectNumbers: Set<Int> get() = offsets.keys + packed.keys

    fun resolve(value: PdfObject?): PdfObject? = when (value) {
        is PdfReference -> object_(value.number)
        else -> value
    }

    fun object_(number: Int): PdfObject? {
        cache[number]?.let { return it }
        packed[number]?.let { return it }
        val at = offsets[number] ?: return null
        val parsed = runCatching { Parser(data, this).parseIndirect(at) }.getOrNull() ?: return null
        val plain = security
            ?.takeIf { number != encryptDictionaryNumber }
            ?.let { decrypt(parsed, number, generations[number] ?: 0, it) }
            ?: parsed
        cache[number] = plain
        return plain
    }

    /**
     * The trailer: where the catalog, the document ID and the encryption
     * dictionary are named. A file saved incrementally has one per save, as a
     * `trailer` keyword or as the dictionary of a cross-reference stream; the
     * later ones win, key by key, which is what an incremental save means.
     */
    fun trailer(): PdfDictionary {
        val found = mutableListOf<Pair<Int, PdfDictionary>>()
        val keyword = "trailer".toByteArray(Charsets.ISO_8859_1)
        var at = data.indexOf(keyword, 0)
        while (at >= 0) {
            val parsed = runCatching { Parser(data, this).parseObjectAt(at + keyword.size).first }.getOrNull()
            if (parsed is PdfDictionary && (parsed["Root"] != null || parsed["Size"] != null)) found += at to parsed
            at = data.indexOf(keyword, at + keyword.size)
        }
        for ((number, offset) in offsets) {
            val stream = object_(number) as? PdfStreamObject ?: continue
            if (name(stream.dictionary["Type"]) == "XRef") found += offset to stream.dictionary
        }
        val merged = LinkedHashMap<String, PdfObject>()
        found.sortedBy { it.first }.forEach { merged.putAll(it.second.entries) }
        return PdfDictionary(merged)
    }

    /**
     * Strings and stream bodies are encrypted; the encryption dictionary and
     * cross-reference streams are not, and neither is metadata the file says it
     * left in the clear. Objects inside an object stream are never decrypted on
     * their own — the stream holding them already was.
     */
    private fun decrypt(value: PdfObject, number: Int, generation: Int, security: PdfStandardSecurity): PdfObject {
        fun strings(item: PdfObject): PdfObject = when (item) {
            is PdfStringObject -> PdfStringObject(security.decryptString(number, generation, item.bytes))
            is PdfArrayObject -> PdfArrayObject(item.items.map(::strings))
            is PdfDictionary -> PdfDictionary(item.entries.mapValues { strings(it.value) })
            else -> item
        }
        if (value !is PdfStreamObject) return strings(value)

        val type = (value.dictionary["Type"] as? PdfNameObject)?.name
        if (type == "XRef") return value
        if (type == "Metadata" && !security.encryptMetadata) return value
        return PdfStreamObject(
            strings(value.dictionary) as PdfDictionary,
            security.decryptStream(number, generation, value.raw),
        )
    }

    fun dictionary(value: PdfObject?): PdfDictionary? = when (val resolved = resolve(value)) {
        is PdfDictionary -> resolved
        is PdfStreamObject -> resolved.dictionary
        else -> null
    }

    fun number(value: PdfObject?): Double? = (resolve(value) as? PdfNumber)?.value
    fun name(value: PdfObject?): String? = (resolve(value) as? PdfNameObject)?.name
    fun array(value: PdfObject?): List<PdfObject>? = (resolve(value) as? PdfArrayObject)?.items

    /** A stream's bytes with its filters undone. */
    fun decoded(stream: PdfStreamObject): ByteArray {
        val filters = when (val filter = resolve(stream.dictionary["Filter"])) {
            is PdfNameObject -> listOf(filter.name)
            is PdfArrayObject -> filter.items.mapNotNull { name(it) }
            else -> emptyList()
        }
        val parameters = when (val parms = resolve(stream.dictionary["DecodeParms"])) {
            is PdfDictionary -> listOf<PdfDictionary?>(parms)
            is PdfArrayObject -> parms.items.map { dictionary(it) }
            else -> emptyList()
        }

        var bytes = stream.raw
        for ((index, filter) in filters.withIndex()) {
            val parameter = parameters.getOrNull(index)
            bytes = when (filter) {
                "FlateDecode", "Fl" -> applyPredictor(inflate(bytes), parameter)
                "LZWDecode", "LZW" -> applyPredictor(lzwDecode(bytes), parameter)
                "ASCIIHexDecode", "AHx" -> asciiHexDecode(bytes)
                "ASCII85Decode", "A85" -> ascii85Decode(bytes)
                "RunLengthDecode", "RL" -> runLengthDecode(bytes)
                // An image filter: the bytes stay as they are and the caller,
                // which is looking for text, will skip it.
                else -> bytes
            }
        }
        return bytes
    }

    /**
     * The object number of every page, in reading order — what a caller needs
     * to put a changed page back. [pages] returns the dictionaries instead,
     * with inherited attributes already merged in.
     */
    fun pageReferences(): List<Int> {
        val out = mutableListOf<Int>()
        val root = findCatalog()?.let { it["Pages"] } ?: return out
        walkPageRefs(root, out, HashSet())
        return out
    }

    private fun walkPageRefs(node: PdfObject?, out: MutableList<Int>, seen: MutableSet<Int>) {
        if (out.size > MAX_PAGES) return
        val number = (node as? PdfReference)?.number
        if (number != null && !seen.add(number)) return
        val dictionary = dictionary(node) ?: return
        val kids = array(dictionary["Kids"])
        if (kids == null) {
            if (number != null) out += number
            return
        }
        for (kid in kids) walkPageRefs(kid, out, seen)
    }

    /** Every page dictionary, in reading order. */
    fun pages(): List<PdfDictionary> {
        val root = findCatalog()
        val pagesRoot = root?.let { dictionary(it["Pages"]) }
        val out = mutableListOf<PdfDictionary>()
        if (pagesRoot != null) {
            walkPages(pagesRoot, (root["Pages"] as? PdfReference)?.number, out, HashSet(), emptyMap(), 0)
        }
        if (out.isEmpty()) {
            // A file whose page tree is unusable still has page objects in it.
            for (number in offsets.keys.sorted()) {
                val dictionary = dictionary(object_(number)) ?: continue
                if (name(dictionary["Type"]) == "Page") out += dictionary
            }
        }
        return out
    }

    /**
     * Walks the page tree, guarding against a cycle **by object number**.
     *
     * Not by dictionary value: [PdfDictionary] is a data class, so two pages
     * that happen to hold the same entries are equal, and a value-keyed guard
     * treats the second one as a loop and stops. Any document with two
     * identical pages — a merged file, a scan of blank sheets — then reports
     * one page and loses the rest, everywhere `pages()` is used.
     */
    private fun walkPages(
        node: PdfDictionary,
        number: Int?,
        out: MutableList<PdfDictionary>,
        seen: MutableSet<Int>,
        inherited: Map<String, PdfObject>,
        depth: Int,
    ) {
        if (number != null && !seen.add(number)) return
        // A node written inline rather than referenced has no number to track,
        // so depth is what stops a malformed file from recursing for ever.
        if (depth > MAX_TREE_DEPTH || out.size > MAX_PAGES) return
        // Resources and MediaBox are inheritable: a page often carries neither
        // and expects to be given its parent's.
        val handDown = inherited.toMutableMap()
        for (key in listOf("Resources", "MediaBox", "CropBox", "Rotate")) {
            node[key]?.let { handDown[key] = it }
        }

        val kids = array(node["Kids"])
        if (kids == null) {
            val merged = handDown + node.entries
            out += PdfDictionary(merged)
            return
        }
        for (kid in kids) {
            val child = dictionary(kid) ?: continue
            walkPages(child, (kid as? PdfReference)?.number, out, seen, handDown, depth + 1)
        }
    }

    private fun findCatalog(): PdfDictionary? {
        for (number in offsets.keys.sorted()) {
            val dictionary = dictionary(object_(number)) ?: continue
            if (name(dictionary["Type"]) == "Catalog" && dictionary["Pages"] != null) return dictionary
        }
        return null
    }

    companion object {
        private const val MAX_PAGES = 10_000

        /** Page trees are shallow; anything deeper is a damaged file. */
        private const val MAX_TREE_DEPTH = 64

        /**
         * Reads a file's objects. With a [password], an encrypted file is
         * decrypted as it is read, and a password that opens nothing throws
         * [PdfWrongPasswordException]. Without one, the bytes are taken as they
         * are — which is what the text extractor has always done.
         */
        fun parse(data: ByteArray, password: String? = null): PdfObjectGraph {
            val graph = PdfObjectGraph(data)
            graph.scanForObjects()
            if (password != null) graph.unlock(password)
            graph.unpackObjectStreams()
            return graph
        }
    }

    private fun unlock(password: String) {
        val trailer = trailer()
        val encrypt = trailer["Encrypt"] ?: return
        val dictionary = dictionary(encrypt) ?: throw PdfUnsupportedEncryptionException("No encryption dictionary")
        val firstId = (array(trailer["ID"])?.firstOrNull()?.let(::resolve) as? PdfStringObject)?.bytes ?: ByteArray(0)
        security = PdfStandardSecurity.open(dictionary, firstId, password) ?: throw PdfWrongPasswordException()
        encryptDictionaryNumber = (encrypt as? PdfReference)?.number
        // Everything read while finding the trailer was read as ciphertext.
        cache.clear()
    }

    /** Finds every `N G obj` header in the file. */
    private fun scanForObjects() {
        var at = 0
        while (at + 3 < data.size) {
            if (data[at] == 'o'.code.toByte() && data[at + 1] == 'b'.code.toByte() &&
                data[at + 2] == 'j'.code.toByte() && !isRegular(data.getOrZero(at + 3))
            ) {
                // Walk back over "<number> <generation> " to the start of the header.
                var cursor = at - 1
                while (cursor >= 0 && isWhitespace(data[cursor])) cursor--
                val generationEnd = cursor
                while (cursor >= 0 && isDigit(data[cursor])) cursor--
                if (generationEnd > cursor) {
                    var between = cursor
                    while (between >= 0 && isWhitespace(data[between])) between--
                    val numberEnd = between
                    while (between >= 0 && isDigit(data[between])) between--
                    if (numberEnd > between && (between < 0 || !isRegular(data[between]))) {
                        val number = String(data, between + 1, numberEnd - between, Charsets.ISO_8859_1)
                            .toIntOrNull()
                        // Later definitions win: that is what an incremental save means.
                        if (number != null) {
                            offsets[number] = between + 1
                            generations[number] = String(data, cursor + 1, generationEnd - cursor, Charsets.ISO_8859_1)
                                .toIntOrNull() ?: 0
                        }
                    }
                }
            }
            at++
        }
    }

    /** PDF 1.5 packs most objects inside compressed streams; those are opened here. */
    private fun unpackObjectStreams() {
        for (number in offsets.keys.toList()) {
            val stream = object_(number) as? PdfStreamObject ?: continue
            if (name(stream.dictionary["Type"]) != "ObjStm") continue
            val count = this.number(stream.dictionary["N"])?.toInt() ?: continue
            val first = this.number(stream.dictionary["First"])?.toInt() ?: continue
            val bytes = runCatching { decoded(stream) }.getOrNull() ?: continue

            val header = Parser(bytes, this)
            val pairs = ArrayList<Pair<Int, Int>>(count)
            var at = 0
            repeat(count * 2) {
                val token = header.readToken(at) ?: return@repeat
                at = token.second
                pairs += (token.first.toIntOrNull() ?: -1) to at
            }
            for (i in 0 until minOf(count, pairs.size / 2)) {
                val objectNumber = pairs[i * 2].first
                val relative = pairs[i * 2 + 1].first
                if (objectNumber < 0 || relative < 0) continue
                if (offsets.containsKey(objectNumber)) continue // a later loose object wins
                val parsed = runCatching {
                    Parser(bytes, this).parseObjectAt(first + relative).first
                }.getOrNull() ?: continue
                packed[objectNumber] = parsed
            }
        }
    }

    // ---- the parser proper --------------------------------------------------

    private class Parser(private val bytes: ByteArray, private val graph: PdfObjectGraph?) {

        fun parseIndirect(headerAt: Int): PdfObject {
            var at = headerAt
            at = skipToken(at) // object number
            at = skipToken(at) // generation
            at = skipToken(at) // "obj"
            val (value, after) = parseObjectAt(at)

            val next = skipWhitespace(after)
            if (matches(next, "stream")) {
                var start = next + "stream".length
                if (bytes.getOrZero(start) == '\r'.code.toByte()) start++
                if (bytes.getOrZero(start) == '\n'.code.toByte()) start++
                val dictionary = value as? PdfDictionary ?: PdfDictionary(emptyMap())

                val declared = (graph?.resolve(dictionary["Length"]) as? PdfNumber)?.int ?: -1
                val end = if (declared >= 0 && start + declared <= bytes.size &&
                    endstreamNear(start + declared)
                ) {
                    start + declared
                } else {
                    // A wrong /Length is common; the marker is the truth.
                    indexOf("endstream", start).let { if (it < 0) bytes.size else it }
                        .let { trimEol(start, it) }
                }
                return PdfStreamObject(dictionary, bytes.copyOfRange(start, end.coerceAtLeast(start)))
            }
            return value
        }

        fun parseObjectAt(start: Int): Pair<PdfObject, Int> {
            var at = skipWhitespace(start)
            if (at >= bytes.size) return PdfNull to at

            return when (val byte = bytes[at].toInt().toChar()) {
                '/' -> {
                    val (name, after) = readName(at)
                    PdfNameObject(name) to after
                }
                '(' -> readLiteralString(at)
                '[' -> {
                    at++
                    val items = mutableListOf<PdfObject>()
                    while (true) {
                        at = skipWhitespace(at)
                        if (at >= bytes.size || bytes[at] == ']'.code.toByte()) { at++; break }
                        val (item, after) = parseObjectAt(at)
                        if (after <= at) { at++; continue }
                        items += item
                        at = after
                    }
                    PdfArrayObject(items) to at
                }
                '<' -> if (bytes.getOrZero(at + 1) == '<'.code.toByte()) readDictionary(at) else readHexString(at)
                else -> {
                    if (byte == 't' && matches(at, "true")) return PdfBoolean(true) to at + 4
                    if (byte == 'f' && matches(at, "false")) return PdfBoolean(false) to at + 5
                    if (byte == 'n' && matches(at, "null")) return PdfNull to at + 4
                    readNumberOrReference(at)
                }
            }
        }

        private fun readDictionary(start: Int): Pair<PdfObject, Int> {
            var at = start + 2
            val entries = LinkedHashMap<String, PdfObject>()
            while (true) {
                at = skipWhitespace(at)
                if (at >= bytes.size) break
                if (bytes[at] == '>'.code.toByte() && bytes.getOrZero(at + 1) == '>'.code.toByte()) {
                    at += 2
                    break
                }
                if (bytes[at] != '/'.code.toByte()) { at++; continue }
                val (key, afterKey) = readName(at)
                val (value, afterValue) = parseObjectAt(afterKey)
                if (afterValue <= afterKey) { at = afterKey + 1; continue }
                entries[key] = value
                at = afterValue
            }
            return PdfDictionary(entries) to at
        }

        private fun readName(start: Int): Pair<String, Int> {
            var at = start + 1
            val out = StringBuilder()
            while (at < bytes.size && isRegular(bytes[at])) {
                val character = bytes[at].toInt().toChar()
                if (character == '#' && at + 2 < bytes.size) {
                    val hex = String(bytes, at + 1, 2, Charsets.ISO_8859_1).toIntOrNull(16)
                    if (hex != null) {
                        out.append(hex.toChar())
                        at += 3
                        continue
                    }
                }
                out.append(character)
                at++
            }
            return out.toString() to at
        }

        private fun readLiteralString(start: Int): Pair<PdfObject, Int> {
            var at = start + 1
            var depth = 1
            val out = ByteArrayOutputStream()
            while (at < bytes.size) {
                when (val character = bytes[at].toInt().toChar()) {
                    '\\' -> {
                        at++
                        when (val escaped = bytes.getOrZero(at).toInt().toChar()) {
                            'n' -> out.write('\n'.code)
                            'r' -> out.write('\r'.code)
                            't' -> out.write('\t'.code)
                            'b' -> out.write('\b'.code)
                            'f' -> out.write(12)
                            '\n' -> Unit
                            '\r' -> if (bytes.getOrZero(at + 1) == '\n'.code.toByte()) at++
                            in '0'..'7' -> {
                                var value = 0
                                var digits = 0
                                while (digits < 3 && bytes.getOrZero(at).toInt().toChar() in '0'..'7') {
                                    value = value * 8 + (bytes[at].toInt() - '0'.code)
                                    at++
                                    digits++
                                }
                                at--
                                out.write(value and 0xFF)
                            }
                            else -> out.write(escaped.code)
                        }
                        at++
                    }
                    '(' -> { depth++; out.write(character.code); at++ }
                    ')' -> {
                        depth--
                        at++
                        if (depth == 0) return PdfStringObject(out.toByteArray()) to at
                        out.write(character.code)
                    }
                    else -> { out.write(bytes[at].toInt() and 0xFF); at++ }
                }
            }
            return PdfStringObject(out.toByteArray()) to at
        }

        private fun readHexString(start: Int): Pair<PdfObject, Int> {
            var at = start + 1
            val digits = StringBuilder()
            while (at < bytes.size && bytes[at] != '>'.code.toByte()) {
                val character = bytes[at].toInt().toChar()
                if (!character.isWhitespace()) digits.append(character)
                at++
            }
            at++
            if (digits.length % 2 == 1) digits.append('0')
            val out = ByteArray(digits.length / 2)
            for (i in out.indices) {
                out[i] = (digits.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: 0).toByte()
            }
            return PdfStringObject(out) to at
        }

        private fun readNumberOrReference(start: Int): Pair<PdfObject, Int> {
            val (token, after) = readToken(start) ?: return PdfNull to start + 1
            val value = token.toDoubleOrNull() ?: return PdfNull to after

            // "12 0 R" is a reference; "12 0" followed by anything else is two numbers.
            if (token.toIntOrNull() != null) {
                val generation = readToken(after)
                if (generation != null && generation.first.toIntOrNull() != null) {
                    val marker = readToken(generation.second)
                    if (marker != null && marker.first == "R") {
                        return PdfReference(token.toInt()) to marker.second
                    }
                }
            }
            return PdfNumber(value) to after
        }

        fun readToken(start: Int): Pair<String, Int>? {
            var at = skipWhitespace(start)
            if (at >= bytes.size) return null
            val begin = at
            while (at < bytes.size && isRegular(bytes[at])) at++
            if (at == begin) return null
            return String(bytes, begin, at - begin, Charsets.ISO_8859_1) to at
        }

        private fun skipToken(start: Int): Int = readToken(start)?.second ?: (start + 1)

        private fun skipWhitespace(start: Int): Int {
            var at = start
            while (at < bytes.size) {
                if (isWhitespace(bytes[at])) { at++; continue }
                if (bytes[at] == '%'.code.toByte()) {
                    while (at < bytes.size && bytes[at] != '\n'.code.toByte() &&
                        bytes[at] != '\r'.code.toByte()
                    ) at++
                    continue
                }
                break
            }
            return at
        }

        private fun matches(at: Int, text: String): Boolean {
            if (at + text.length > bytes.size) return false
            for (i in text.indices) if (bytes[at + i] != text[i].code.toByte()) return false
            return true
        }

        private fun endstreamNear(at: Int): Boolean {
            for (offset in 0..3) if (matches(at + offset, "endstream")) return true
            return false
        }

        private fun indexOf(text: String, from: Int): Int {
            var at = from
            while (at + text.length <= bytes.size) {
                if (matches(at, text)) return at
                at++
            }
            return -1
        }

        private fun trimEol(start: Int, end: Int): Int {
            var at = end
            if (at > start && bytes.getOrZero(at - 1) == '\n'.code.toByte()) at--
            if (at > start && bytes.getOrZero(at - 1) == '\r'.code.toByte()) at--
            return at
        }
    }
}

// ---- byte helpers -----------------------------------------------------------

private fun ByteArray.getOrZero(at: Int): Byte = if (at in indices) this[at] else 0

private fun ByteArray.indexOf(needle: ByteArray, from: Int): Int {
    var at = from
    while (at + needle.size <= size) {
        var hit = true
        for (i in needle.indices) if (this[at + i] != needle[i]) { hit = false; break }
        if (hit) return at
        at++
    }
    return -1
}

internal fun isWhitespace(byte: Byte): Boolean = when (byte.toInt()) {
    0, 9, 10, 12, 13, 32 -> true
    else -> false
}

internal fun isDigit(byte: Byte): Boolean = byte >= '0'.code.toByte() && byte <= '9'.code.toByte()

/** Not whitespace and not one of the characters that ends a token. */
internal fun isRegular(byte: Byte): Boolean {
    if (isWhitespace(byte)) return false
    return when (byte.toInt().toChar()) {
        '(', ')', '<', '>', '[', ']', '{', '}', '/', '%' -> false
        else -> true
    }
}

// ---- filters ----------------------------------------------------------------

internal fun inflate(bytes: ByteArray): ByteArray {
    if (bytes.isEmpty()) return bytes
    for (raw in listOf(false, true)) {
        val inflater = Inflater(raw)
        try {
            // Some writers leave a byte of junk in front of the stream.
            val offset = if (raw) 1 else 0
            if (offset >= bytes.size) continue
            inflater.setInput(bytes, offset, bytes.size - offset)
            val out = ByteArrayOutputStream(bytes.size * 4)
            val buffer = ByteArray(16 * 1024)
            var guard = 0
            while (!inflater.finished() && guard++ < 100_000) {
                val produced = try {
                    inflater.inflate(buffer)
                } catch (_: Exception) {
                    break
                }
                if (produced == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    out.write(buffer, 0, produced)
                }
            }
            if (out.size() > 0) return out.toByteArray()
        } finally {
            inflater.end()
        }
    }
    return ByteArray(0)
}

/**
 * Undoes the row filtering some streams apply before compression. Without this a
 * predicted stream inflates to bytes that look like data and decode to nonsense.
 */
internal fun applyPredictor(bytes: ByteArray, parameters: PdfDictionary?): ByteArray {
    val predictor = ((parameters?.get("Predictor") as? PdfNumber)?.int) ?: 1
    if (predictor <= 1) return bytes
    val colors = ((parameters?.get("Colors") as? PdfNumber)?.int) ?: 1
    val bits = ((parameters?.get("BitsPerComponent") as? PdfNumber)?.int) ?: 8
    val columns = ((parameters?.get("Columns") as? PdfNumber)?.int) ?: 1
    val bytesPerPixel = maxOf(1, colors * bits / 8)
    val rowLength = (columns * colors * bits + 7) / 8
    if (rowLength <= 0) return bytes

    if (predictor == 2) return bytes // TIFF predictor: only meaningful for images

    val out = ByteArrayOutputStream(bytes.size)
    val previous = ByteArray(rowLength)
    var at = 0
    while (at + 1 + rowLength <= bytes.size) {
        val tag = bytes[at].toInt() and 0xFF
        val row = bytes.copyOfRange(at + 1, at + 1 + rowLength)
        at += 1 + rowLength
        for (i in row.indices) {
            val left = if (i >= bytesPerPixel) row[i - bytesPerPixel].toInt() and 0xFF else 0
            val up = previous[i].toInt() and 0xFF
            val upperLeft = if (i >= bytesPerPixel) previous[i - bytesPerPixel].toInt() and 0xFF else 0
            val raw = row[i].toInt() and 0xFF
            val value = when (tag) {
                0 -> raw
                1 -> raw + left
                2 -> raw + up
                3 -> raw + (left + up) / 2
                4 -> {
                    val p = left + up - upperLeft
                    val pa = Math.abs(p - left)
                    val pb = Math.abs(p - up)
                    val pc = Math.abs(p - upperLeft)
                    raw + if (pa <= pb && pa <= pc) left else if (pb <= pc) up else upperLeft
                }
                else -> raw
            }
            row[i] = (value and 0xFF).toByte()
        }
        out.write(row)
        System.arraycopy(row, 0, previous, 0, rowLength)
    }
    return out.toByteArray()
}

internal fun asciiHexDecode(bytes: ByteArray): ByteArray {
    val digits = StringBuilder()
    for (byte in bytes) {
        val character = byte.toInt().toChar()
        if (character == '>') break
        if (!character.isWhitespace()) digits.append(character)
    }
    if (digits.length % 2 == 1) digits.append('0')
    val out = ByteArray(digits.length / 2)
    for (i in out.indices) out[i] = (digits.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: 0).toByte()
    return out
}

internal fun ascii85Decode(bytes: ByteArray): ByteArray {
    val out = ByteArrayOutputStream(bytes.size)
    var tuple = 0L
    var count = 0
    var at = 0
    if (bytes.size >= 2 && bytes[0] == '<'.code.toByte() && bytes[1] == '~'.code.toByte()) at = 2
    while (at < bytes.size) {
        val character = bytes[at].toInt().toChar()
        at++
        if (character.isWhitespace()) continue
        if (character == '~') break
        if (character == 'z' && count == 0) { out.write(ByteArray(4)); continue }
        if (character < '!' || character > 'u') continue
        tuple = tuple * 85 + (character - '!')
        count++
        if (count == 5) {
            for (shift in 3 downTo 0) out.write(((tuple shr (shift * 8)) and 0xFF).toInt())
            tuple = 0
            count = 0
        }
    }
    if (count > 1) {
        repeat(5 - count) { tuple = tuple * 85 + 84 }
        for (shift in 3 downTo 4 - (count - 1)) out.write(((tuple shr (shift * 8)) and 0xFF).toInt())
    }
    return out.toByteArray()
}

internal fun runLengthDecode(bytes: ByteArray): ByteArray {
    val out = ByteArrayOutputStream(bytes.size * 2)
    var at = 0
    while (at < bytes.size) {
        val length = bytes[at].toInt() and 0xFF
        at++
        when {
            length == 128 -> break
            length < 128 -> {
                val take = minOf(length + 1, bytes.size - at)
                if (take <= 0) break
                out.write(bytes, at, take)
                at += take
            }
            else -> {
                if (at >= bytes.size) break
                val repeated = bytes[at]
                repeat(257 - length) { out.write(repeated.toInt()) }
                at++
            }
        }
    }
    return out.toByteArray()
}

/** The LZW variant PDF uses: 9-bit codes growing to 12, with explicit clear codes. */
internal fun lzwDecode(bytes: ByteArray): ByteArray {
    val out = ByteArrayOutputStream(bytes.size * 3)
    var table = lzwInitialTable()
    var codeLength = 9
    var previous: ByteArray? = null
    var buffer = 0L
    var bits = 0
    var at = 0

    while (at < bytes.size || bits >= codeLength) {
        while (bits < codeLength && at < bytes.size) {
            buffer = (buffer shl 8) or (bytes[at].toLong() and 0xFF)
            bits += 8
            at++
        }
        if (bits < codeLength) break
        val code = ((buffer shr (bits - codeLength)) and ((1L shl codeLength) - 1)).toInt()
        bits -= codeLength

        when {
            code == 256 -> {
                table = lzwInitialTable()
                codeLength = 9
                previous = null
            }
            code == 257 -> return out.toByteArray()
            else -> {
                val entry = when {
                    code < table.size -> table[code]
                    previous != null -> previous + previous[0]
                    else -> break
                }
                out.write(entry)
                if (previous != null) table.add(previous + entry[0])
                previous = entry
                codeLength = when {
                    table.size >= 4095 -> 12
                    table.size >= 2047 -> 12
                    table.size >= 1023 -> 11
                    table.size >= 511 -> 10
                    else -> 9
                }
            }
        }
    }
    return out.toByteArray()
}

private fun lzwInitialTable(): ArrayList<ByteArray> {
    val table = ArrayList<ByteArray>(4096)
    for (i in 0 until 256) table.add(byteArrayOf(i.toByte()))
    table.add(ByteArray(0)) // 256, clear
    table.add(ByteArray(0)) // 257, end
    return table
}
