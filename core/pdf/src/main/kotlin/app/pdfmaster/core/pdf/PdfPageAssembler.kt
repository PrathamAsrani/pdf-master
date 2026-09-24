package app.pdfmaster.core.pdf

import java.io.ByteArrayOutputStream

/**
 * Builds one PDF out of pages taken from others.
 *
 * This is what merging and splitting share, and the reason both are worth
 * having: a page is *copied*, not redrawn. Every object the page reaches —
 * its content streams, fonts, images, annotations — is carried across byte for
 * byte with its filters intact, so text stays selectable, a scan keeps its
 * original image, and fifty merged pages weigh what the fifty pages weighed.
 * Rendering each page to a bitmap instead would be a tenth of this code and
 * would turn every document into a heavy, unsearchable photograph of itself.
 *
 * Two things this gets right that a naive copy does not:
 *
 * - **Shared objects stay shared.** One memo per source file, so a font used on
 *   forty pages is copied once. Without it, a forty-page merge embeds forty
 *   copies of the same font and the file is enormous.
 * - **Inherited page attributes are resolved.** `/Resources`, `/MediaBox`,
 *   `/CropBox` and `/Rotate` may live on an ancestor of the page rather than on
 *   the page itself. Pulled out of its tree and dropped into a new one, a page
 *   that inherited its size would lose it — and a page with no MediaBox is US
 *   Letter by default, so half a merged document would silently change size.
 *
 * The input must already be decrypted; [PdfUnlocker] does that upstream, and
 * raw stream bytes copied out of a file still encrypted would be gibberish.
 */
internal class PdfPageAssembler {

    private val buffer = ByteArrayOutputStream()
    private val writer = PdfObjectWriter(buffer)

    // Reserved first so pages can point at the tree that does not exist yet.
    private val pagesNumber = writer.allocate()
    private val catalogNumber = writer.allocate()
    private val pages = ArrayList<Int>()

    val pageCount: Int get() = pages.size

    /**
     * Copies one page of [graph] into the document being built. Pass the same
     * [memo] for every page of one source file so its shared objects are
     * copied once.
     */
    fun add(graph: PdfObjectGraph, page: PdfDictionary, memo: MutableMap<Int, Int>) {
        val number = writer.allocate()
        val entries = LinkedHashMap<String, PdfObject>()

        for ((key, value) in page.entries) {
            // The old parent is a node in a tree this page is leaving.
            if (key == "Parent") continue
            entries[key] = copy(graph, value, memo)
        }
        for (key in INHERITABLE) {
            if (key in entries) continue
            inherited(graph, page, key)?.let { entries[key] = copy(graph, it, memo) }
        }
        entries["Parent"] = PdfReference(pagesNumber)
        entries["Type"] = PdfNameObject("Page")

        writer.writeObject(number, serialize(PdfDictionary(entries)))
        pages.add(number)
    }

    /** A new memo, for one source file. */
    fun memo(): MutableMap<Int, Int> = HashMap()

    fun finish(): ByteArray {
        check(pages.isNotEmpty()) { "A PDF must have at least one page." }
        writer.writeObject(
            pagesNumber,
            "<< /Type /Pages /Count ${pages.size} /Kids [${pages.joinToString(" ") { "$it 0 R" }}] >>",
        )
        writer.writeObject(catalogNumber, "<< /Type /Catalog /Pages $pagesNumber 0 R >>")
        writer.finish(catalogNumber)
        return buffer.toByteArray()
    }

    /**
     * Deep-copies a value, following references into the source file.
     *
     * The memo is written *before* recursing, so a structure that points back
     * at itself — an annotation naming its own page, a resource dictionary
     * reachable two ways — terminates instead of recursing until the stack
     * gives out.
     */
    private fun copy(graph: PdfObjectGraph, value: PdfObject, memo: MutableMap<Int, Int>): PdfObject =
        when (value) {
            is PdfReference -> PdfReference(copyObject(graph, value.number, memo))
            is PdfDictionary -> PdfDictionary(value.entries.mapValues { copy(graph, it.value, memo) })
            is PdfArrayObject -> PdfArrayObject(value.items.map { copy(graph, it, memo) })
            else -> value
        }

    private fun copyObject(graph: PdfObjectGraph, source: Int, memo: MutableMap<Int, Int>): Int {
        memo[source]?.let { return it }

        val number = writer.allocate()
        memo[source] = number

        when (val value = graph.object_(source)) {
            is PdfStreamObject -> {
                val dictionary = PdfDictionary(
                    value.dictionary.entries
                        .filterKeys { it != "Length" }
                        .mapValues { copy(graph, it.value, memo) }
                )
                // Raw bytes and the original /Filter: nothing is re-encoded, so
                // nothing can be degraded in the copying.
                writer.writeStream(
                    number,
                    serialize(dictionary).removeSurrounding("<<", ">>"),
                    value.raw,
                )
            }
            null -> writer.writeObject(number, "null")
            else -> writer.writeObject(number, serialize(copy(graph, value, memo)))
        }
        return number
    }

    /** Walks up `/Parent` for an attribute the page did not carry itself. */
    private fun inherited(graph: PdfObjectGraph, page: PdfDictionary, key: String): PdfObject? {
        var node: PdfDictionary? = graph.dictionary(page["Parent"])
        var guard = 0
        while (node != null && guard++ < MAX_TREE_DEPTH) {
            node[key]?.let { return it }
            node = graph.dictionary(node["Parent"])
        }
        return null
    }

    private companion object {
        /** Page attributes a PDF may keep on an ancestor instead of the page. */
        val INHERITABLE = listOf("Resources", "MediaBox", "CropBox", "Rotate")

        /** A malformed file can point a node at its own ancestor. */
        const val MAX_TREE_DEPTH = 64
    }
}
