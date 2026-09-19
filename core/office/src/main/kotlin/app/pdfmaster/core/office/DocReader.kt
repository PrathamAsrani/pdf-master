package app.pdfmaster.core.office

import app.pdfmaster.core.model.DocBlock
import app.pdfmaster.core.model.RichDocument
import app.pdfmaster.core.model.TextRun
import java.io.File
import java.nio.charset.Charset

/**
 * Reads a Word 97-2003 binary .doc.
 *
 * The text of a .doc is not stored in one place and not in one encoding. It is
 * scattered through the WordDocument stream in *pieces*, and a table in another
 * stream — the piece table, reached through the FIB — says where each piece
 * starts, how long it is, and whether it was written one byte per character or
 * two. Read the stream without it and you get the document's text interleaved
 * with deleted fragments and undo history, which is the classic way this format
 * is got wrong.
 *
 * What comes across: the text, its paragraph breaks, its page breaks, and the
 * text of table cells. What does not: character and paragraph formatting. Bold,
 * italic and heading levels live in a separate set of binary property tables
 * (the CHPX and PAPX bin tables) that are a substantial format of their own, and
 * a converter that guessed at them would be inventing structure rather than
 * carrying it. The reader says so in [RichDocument.notes] so the UI can pass
 * that on instead of the user discovering it in the output.
 */
class DocReader {

    fun read(file: File): RichDocument = read(file.readBytes())

    fun read(bytes: ByteArray): RichDocument {
        val container = CompoundFile.parse(bytes)
        val wordDocument = container.stream("WordDocument")
            ?: throw OfficeFormatException("This .doc file has no document stream.")
        if (u16(wordDocument, 0) != FIB_SIGNATURE) {
            throw OfficeFormatException("This is not a Word 97-2003 document.")
        }

        // Bit 9 of the FIB flags picks which of the two table streams is live;
        // the other is the previous save and is usually stale.
        val useSecondTable = (u16(wordDocument, 0x0A) and 0x0200) != 0
        val tableName = if (useSecondTable) "1Table" else "0Table"
        val table = container.stream(tableName)
            ?: container.stream(if (useSecondTable) "0Table" else "1Table")
            ?: throw OfficeFormatException("This .doc file has no table stream.")

        val (clxOffset, clxLength) = locateClx(wordDocument)
        val pieces = readPieceTable(table, clxOffset, clxLength)
        val text = pieces.joinToString("") { it.decode(wordDocument) }

        return RichDocument(
            blocks = blocksFrom(text),
            notes = listOf(
                "Bold, italic and heading styles are not carried over from a .doc file — " +
                    "its text and paragraphs are.",
            ),
        )
    }

    // ---- the FIB ------------------------------------------------------------

    /**
     * Finds the piece table's position, which is entry 33 of the FIB's
     * file-offset array.
     *
     * The array's start is computed by walking the three variable-length blocks
     * in front of it rather than assumed, because a Word 2000+ file writes more
     * entries than a Word 97 one. The well-known constant is kept as a fallback
     * for files whose declared sizes are nonsense.
     */
    private fun locateClx(fib: ByteArray): Pair<Int, Int> {
        val computed = runCatching {
            val csw = u16(fib, 0x20)
            val cslwAt = 0x22 + csw * 2
            val cslw = u16(fib, cslwAt)
            val cbRgFcLcbAt = cslwAt + 2 + cslw * 4
            val rgFcLcbAt = cbRgFcLcbAt + 2
            val entries = u16(fib, cbRgFcLcbAt)
            if (entries <= CLX_INDEX || rgFcLcbAt + (CLX_INDEX + 1) * 8 > fib.size) null
            else rgFcLcbAt + CLX_INDEX * 8
        }.getOrNull()

        val at = computed ?: FALLBACK_CLX_OFFSET
        val offset = u32(fib, at).toInt()
        val length = u32(fib, at + 4).toInt()
        if (offset < 0 || length <= 0) throw OfficeFormatException("This .doc file has no readable text index.")
        return offset to length
    }

    // ---- the piece table ----------------------------------------------------

    private class Piece(val fileOffset: Int, val characters: Int, val compressed: Boolean) {
        fun decode(source: ByteArray): String {
            val byteCount = if (compressed) characters else characters * 2
            if (fileOffset < 0 || byteCount <= 0 || fileOffset + byteCount > source.size) return ""
            val slice = source.copyOfRange(fileOffset, fileOffset + byteCount)
            return if (compressed) String(slice, CP1252) else String(slice, Charsets.UTF_16LE)
        }
    }

    private fun readPieceTable(table: ByteArray, clxOffset: Int, clxLength: Int): List<Piece> {
        var at = clxOffset
        val end = minOf(clxOffset + clxLength, table.size)

        while (at < end) {
            when (table[at].toInt() and 0xFF) {
                CLXT_GRPPRL -> {
                    // A run of formatting properties in front of the piece table.
                    val size = u16(table, at + 1)
                    at += 3 + size
                }
                CLXT_PLCFPCD -> {
                    val length = u32(table, at + 1).toInt()
                    return parsePlcPcd(table, at + 5, length)
                }
                else -> break
            }
        }
        throw OfficeFormatException("This .doc file has no readable text index.")
    }

    /**
     * A PLC: n+1 character positions, then n eight-byte descriptors. The size of
     * one entry is therefore 4 + 8, which is what gives n.
     */
    private fun parsePlcPcd(table: ByteArray, at: Int, length: Int): List<Piece> {
        if (at < 0 || length < 4 || at + length > table.size) {
            throw OfficeFormatException("This .doc file has a damaged text index.")
        }
        val count = (length - 4) / 12
        if (count <= 0) return emptyList()

        val pieces = ArrayList<Piece>(count)
        val descriptorsAt = at + (count + 1) * 4
        for (i in 0 until count) {
            val startCp = u32(table, at + i * 4).toInt()
            val endCp = u32(table, at + (i + 1) * 4).toInt()
            val characters = endCp - startCp
            if (characters <= 0) continue

            val descriptor = descriptorsAt + i * 8
            val fc = u32(table, descriptor + 2)
            // Bit 30 set means the piece is single-byte, and the real offset is
            // the field with that bit cleared, halved.
            val compressed = (fc and 0x4000_0000L) != 0L
            val offset = if (compressed) ((fc and 0x3FFF_FFFFL) / 2).toInt() else (fc and 0x3FFF_FFFFL).toInt()
            pieces += Piece(offset, characters, compressed)
        }
        return pieces
    }

    // ---- text into blocks ---------------------------------------------------

    /**
     * Word's text is one long string in which control characters carry the
     * structure: a carriage return ends a paragraph, 0x07 ends a table cell,
     * 0x0C is a page break, and a field is three markers with its instruction
     * between the first two — the part a reader is never meant to see.
     */
    private fun blocksFrom(text: String): List<DocBlock> {
        val blocks = mutableListOf<DocBlock>()
        val paragraph = StringBuilder()
        var inFieldInstruction = false

        fun endParagraph() {
            val line = paragraph.toString().trimEnd()
            paragraph.setLength(0)
            blocks += DocBlock.Text(if (line.isEmpty()) emptyList() else listOf(TextRun(line)))
        }

        for (character in text) {
            when (character) {
                FIELD_BEGIN -> inFieldInstruction = true
                FIELD_SEPARATOR -> inFieldInstruction = false
                FIELD_END -> inFieldInstruction = false
                '\r', CELL_MARK -> if (!inFieldInstruction) endParagraph()
                PAGE_BREAK -> if (!inFieldInstruction) {
                    endParagraph()
                    blocks += DocBlock.PageBreak
                }
                LINE_BREAK -> if (!inFieldInstruction) paragraph.append('\n')
                NON_BREAKING_SPACE -> if (!inFieldInstruction) paragraph.append(' ')
                NON_BREAKING_HYPHEN -> if (!inFieldInstruction) paragraph.append('-')
                OPTIONAL_HYPHEN, PICTURE, DRAWN_OBJECT, FOOTNOTE_REF, ANNOTATION_REF -> Unit
                '\u0000' -> Unit // padding at the end of a piece
                else -> if (!inFieldInstruction) paragraph.append(character)
            }
        }
        if (paragraph.isNotEmpty()) endParagraph()

        return blocks.trimBlankEdges()
    }

    private companion object {
        const val FIB_SIGNATURE = 0xA5EC
        const val CLX_INDEX = 33
        const val FALLBACK_CLX_OFFSET = 0x01A2
        const val CLXT_GRPPRL = 1
        const val CLXT_PLCFPCD = 2

        const val FOOTNOTE_REF = '\u0002'
        const val ANNOTATION_REF = '\u0005'
        const val CELL_MARK = '\u0007'
        const val DRAWN_OBJECT = '\u0008'
        const val LINE_BREAK = '\u000B'
        const val PAGE_BREAK = '\u000C'
        const val FIELD_BEGIN = '\u0013'
        const val FIELD_SEPARATOR = '\u0014'
        const val FIELD_END = '\u0015'
        const val PICTURE = '\u0001'
        const val NON_BREAKING_HYPHEN = '\u001E'
        const val OPTIONAL_HYPHEN = '\u001F'
        const val NON_BREAKING_SPACE = '\u00A0'

        /** Single-byte pieces are Windows-1252, not Latin-1: the quotes differ. */
        val CP1252: Charset = runCatching { Charset.forName("windows-1252") }
            .getOrDefault(Charsets.ISO_8859_1)
    }
}
