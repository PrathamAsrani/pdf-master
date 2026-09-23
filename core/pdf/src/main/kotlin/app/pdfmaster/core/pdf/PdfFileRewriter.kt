package app.pdfmaster.core.pdf

import java.io.OutputStream

/**
 * Writes an existing PDF back out, object for object, with changes.
 *
 * Every object keeps its number, so every reference in the file stays valid;
 * objects that only existed to hold other objects (object streams,
 * cross-reference streams) are dropped, since their contents are written loose
 * and a plain xref table is built at the end.
 *
 * Two callers, two reasons: the unlocker rewrites a decrypted file unchanged,
 * and the editor replaces a page dictionary and appends the objects its edits
 * need. Nothing here interprets a page — it moves objects.
 */
internal class PdfFileRewriter(private val graph: PdfObjectGraph) {

    private val trailer = graph.trailer()
    private val replacements = HashMap<Int, PdfObject>()
    private val additions = LinkedHashMap<Int, (PdfObjectWriter) -> Unit>()
    private val dropped = HashSet<Int>()
    private var next = (graph.objectNumbers.maxOrNull() ?: 0) + 1

    init {
        (trailer["Encrypt"] as? PdfReference)?.let { dropped += it.number }
    }

    /** Puts [value] in place of the object numbered [number]. */
    fun replace(number: Int, value: PdfObject) {
        replacements[number] = value
    }

    /** Reserves a number that can be referenced before its object is written. */
    fun reserve(): Int = next++

    fun fill(number: Int, body: String) {
        additions[number] = { it.writeObject(number, body) }
    }

    /**
     * Fills a reserved number with whatever [block] writes. Used by the font
     * and image writers, which allocate objects of their own as they go.
     */
    fun fillWith(number: Int, block: (PdfObjectWriter) -> Unit) {
        additions[number] = block
    }

    fun fillStream(number: Int, dictionaryBody: String, bytes: ByteArray, compress: Boolean = false) {
        additions[number] = { it.writeStream(number, dictionaryBody, bytes, compress) }
    }

    fun addObject(body: String): Int = reserve().also { fill(it, body) }

    fun addStream(dictionaryBody: String, bytes: ByteArray, compress: Boolean = false): Int =
        reserve().also { fillStream(it, dictionaryBody, bytes, compress) }

    fun write(out: OutputStream) {
        // A trailer that names no catalog is a damaged file, not a hopeless
        // one: the catalog is still an object in it, so go and find it.
        val root = (trailer["Root"] as? PdfReference) ?: catalogBySearch() ?: error("No catalog")
        val writer = PdfObjectWriter(out)
        val highest = next - 1
        repeat(highest) { writer.allocate() }

        for (number in 1..highest) {
            val addition = additions[number]
            if (addition != null) {
                addition(writer)
                continue
            }
            val value = if (number in dropped) null else replacements[number] ?: graph.object_(number)
            when {
                value is PdfStreamObject && name(value.dictionary["Type"]) in CONTAINERS ->
                    writer.writeObject(number, "null")
                value is PdfStreamObject -> writer.writeStream(
                    number,
                    serialize(PdfDictionary(value.dictionary.entries - "Length")).removeSurrounding("<<", ">>"),
                    value.raw,
                )
                value != null -> writer.writeObject(number, serialize(value))
                else -> writer.writeObject(number, "null")
            }
        }

        val extra = buildString {
            trailer["Info"]?.let { append("/Info ").append(serialize(it)).append(' ') }
            trailer["ID"]?.let { append("/ID ").append(serialize(it)) }
        }
        writer.finish(root.number, extra)
    }

    private fun catalogBySearch(): PdfReference? = graph.objectNumbers.sorted().firstOrNull { number ->
        val dictionary = graph.dictionary(graph.object_(number))
        name(dictionary?.get("Type")) == "Catalog" && dictionary?.get("Pages") != null
    }?.let { PdfReference(it) }

    private fun name(value: PdfObject?) = (value as? PdfNameObject)?.name

    private companion object {
        /** Containers rebuilt as loose objects and a plain xref. */
        val CONTAINERS = setOf("ObjStm", "XRef")
    }
}
