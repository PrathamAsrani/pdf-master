package app.pdfmaster.core.model

/**
 * The middle ground every conversion passes through.
 *
 * A Word file and a PDF disagree about almost everything — one is a flow of
 * styled paragraphs, the other a set of fixed sheets with glyphs nailed to
 * coordinates — so nothing is converted directly from one to the other. Each
 * reader lowers its format into this, and each writer raises this into its own.
 * That keeps the readers and writers independent: a third format later is one
 * reader and one writer, not four converters.
 *
 * It is deliberately small. It holds what survives a round trip through both
 * formats and nothing else, because a field the PDF side cannot honour is a
 * promise the UI would be making falsely.
 */
data class RichDocument(
    val blocks: List<DocBlock> = emptyList(),
    val images: List<DocImage> = emptyList(),
    /** What the reader could not carry across, in words a person can read. */
    val notes: List<String> = emptyList(),
    /** The sheet the source used. A document set on Letter should not come back on A4. */
    val page: PageSetup = PageSetup(),
) {
    val isEmpty: Boolean get() = blocks.isEmpty()

    /** Every character of body text, used for counting and for tests. */
    val plainText: String
        get() = blocks.joinToString("\n") { block ->
            when (block) {
                is DocBlock.Rule -> ""
                is DocBlock.Text -> block.runs.joinToString("") { it.text }
                is DocBlock.Table -> block.rows.joinToString("\n") { row ->
                    row.joinToString("\t") { cell -> cell.joinToString("") { it.text } }
                }
                is DocBlock.Picture -> ""
                DocBlock.PageBreak -> ""
            }
        }
}

/**
 * A stretch of text that shares one appearance.
 *
 * Size and colour are carried per run, not per paragraph. A résumé sets the name
 * at 16pt navy, its section headings at 11pt navy and its body at 10pt black,
 * and puts a job title in bold on the same line as its dates in regular — flatten
 * any of that to the paragraph and the document arrives looking like a plain
 * text file, which is exactly what happens when a converter only tracks styles.
 */
data class TextRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    /** Points. 0 means "whatever the paragraph style says". */
    val sizePt: Float = 0f,
    /** 0xRRGGBB, or [NO_COLOR] for the default. */
    val colorRgb: Int = NO_COLOR,
) {
    companion object {
        const val NO_COLOR = -1
    }
}

/** Where a paragraph sits across the measure. */
enum class TextAlignment { START, CENTER, END }

/** The sheet, in points, with its margins. Defaults to A4 at one inch. */
data class PageSetup(
    val widthPt: Float = 595f,
    val heightPt: Float = 842f,
    val marginLeftPt: Float = 72f,
    val marginRightPt: Float = 72f,
    val marginTopPt: Float = 72f,
    val marginBottomPt: Float = 72f,
) {
    val contentWidthPt: Float get() = (widthPt - marginLeftPt - marginRightPt).coerceAtLeast(72f)
    val isLandscape: Boolean get() = widthPt > heightPt
}

/** How a paragraph carries itself: its size, weight and indent all follow from this. */
enum class ParagraphStyle {
    BODY,
    TITLE,
    HEADING_1,
    HEADING_2,
    HEADING_3,
    BULLET,
    NUMBERED,
    QUOTE,
    ;

    val isHeading: Boolean get() = this == TITLE || this == HEADING_1 || this == HEADING_2 || this == HEADING_3
    val isList: Boolean get() = this == BULLET || this == NUMBERED
}

sealed interface DocBlock {

    /** A paragraph. [indent] counts nesting levels for a list, 0 otherwise. */
    data class Text(
        val runs: List<TextRun>,
        val style: ParagraphStyle = ParagraphStyle.BODY,
        val indent: Int = 0,
        /** The number shown by a NUMBERED item; the reader counts these, not the writer. */
        val number: Int = 0,
        val alignment: TextAlignment = TextAlignment.START,
        /** Points of space above and below, as measured on the page it came from. */
        val spaceBeforePt: Float = 0f,
        val spaceAfterPt: Float = 0f,
        /**
         * The list marker exactly as the source drew it — "•", "o", "1." — or
         * empty when the list is structural and the reader should draw its own.
         *
         * A PDF has no lists, only a glyph at a position, and the glyph it used
         * is the one the document is supposed to show. Replacing it with the
         * bullet *we* would have chosen is how a converted document stops looking
         * like the original: the levels come out as the wrong shapes and a
         * hand-numbered list gets renumbered from one.
         */
        val marker: String = "",
        /**
         * Points the first line hangs to the left of the rest, i.e. Word's
         * hanging indent. This is what keeps the wrapped lines of a bullet
         * aligned with its text rather than with its marker.
         */
        val hangingIndentPt: Float = 0f,
        /**
         * True when the line held two groups far apart — a job title on the left
         * and its dates on the right. Written as a right tab stop rather than a
         * run of spaces, which is what keeps them aligned when the text reflows.
         */
        val hasRightTab: Boolean = false,
        /** Points of hanging indent from the left margin. */
        val indentPt: Float = 0f,
    ) : DocBlock {
        val isBlank: Boolean get() = runs.all { it.text.isBlank() }
    }

    /**
     * A horizontal rule. Word has no line object, so this is written as an empty
     * paragraph carrying a bottom border — the same trick Word itself uses.
     */
    data class Rule(
        val colorRgb: Int = TextRun.NO_COLOR,
        val thicknessPt: Float = 1f,
        val widthFraction: Float = 1f,
    ) : DocBlock

    /** A picture, by index into [RichDocument.images]. */
    data class Picture(val imageIndex: Int) : DocBlock

    /**
     * A table, as rows of cells of runs. Cells are plain text only: a nested
     * table is flattened by the reader rather than modelled, because a PDF page
     * has no way to grow a cell and the layout would be a lie.
     */
    data class Table(val rows: List<List<List<TextRun>>>) : DocBlock {
        val columnCount: Int get() = rows.maxOfOrNull { it.size } ?: 0
    }

    /** An explicit break. Whole pages of a converted PDF land on these. */
    data object PageBreak : DocBlock
}

/** An image lifted whole out of the source, in the bytes it was already stored as. */
data class DocImage(
    val bytes: ByteArray,
    val mimeType: String,
    val widthPx: Int = 0,
    val heightPx: Int = 0,
) {
    // Data classes compare arrays by identity, which would make two identical
    // images unequal and break the reader tests. Compared by content instead.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DocImage) return false
        return mimeType == other.mimeType &&
            widthPx == other.widthPx &&
            heightPx == other.heightPx &&
            bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + widthPx
        result = 31 * result + heightPx
        return result
    }
}

/** The formats the converter understands, and how to recognise one. */
enum class DocumentFormat(val extension: String, val mimeType: String) {
    PDF("pdf", "application/pdf"),
    DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    DOC("doc", "application/msword"),
    PPTX("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    ;

    val isWord: Boolean get() = this == DOCX || this == DOC
    val isPresentation: Boolean get() = this == PPTX
    val isSpreadsheet: Boolean get() = this == XLSX

    companion object {
        /**
         * Chosen by content, not by name: a file called .doc is very often a
         * .docx underneath, and the two formats share nothing, so guessing from
         * the extension alone produces a parser error rather than a conversion.
         */
        fun sniff(header: ByteArray, fileName: String? = null): DocumentFormat? {
            if (header.size >= 4) {
                // %PDF
                if (header[0] == 0x25.toByte() && header[1] == 0x50.toByte() &&
                    header[2] == 0x44.toByte() && header[3] == 0x46.toByte()
                ) return PDF
                // PK.. — a zip. So is every .docx *and* every .pptx, so the
                // header alone cannot tell them apart; only what is inside can,
                // and the caller has to hand over enough bytes to see it.
                if (header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()) {
                    return zipKind(header) ?: fromName(fileName) ?: DOCX
                }
            }
            // OLE2 compound file: D0 CF 11 E0 A1 B1 1A E1
            if (header.size >= 8 && header[0] == 0xD0.toByte() && header[1] == 0xCF.toByte() &&
                header[2] == 0x11.toByte() && header[3] == 0xE0.toByte()
            ) return DOC

            return fromName(fileName)
        }

        private fun fromName(fileName: String?): DocumentFormat? =
            when (fileName?.substringAfterLast('.', "")?.lowercase()) {
                "pdf" -> PDF
                "docx" -> DOCX
                "doc" -> DOC
                "pptx" -> PPTX
                "xlsx" -> XLSX
                else -> null
            }

        /**
         * Which OOXML package this is, from the part names inside it.
         *
         * A .docx and a .pptx are both zips beginning "PK", and the first entry
         * of either is usually `[Content_Types].xml`, so the two are
         * indistinguishable from a few header bytes. The content-types part
         * does name them, and it is stored near the front, so a few kilobytes
         * is enough — and a name is only consulted when the bytes stay silent,
         * because a .pptx renamed .docx is still a .pptx.
         */
        private fun zipKind(bytes: ByteArray): DocumentFormat? {
            val text = String(bytes, 0, bytes.size.coerceAtMost(SNIFF_BYTES), Charsets.ISO_8859_1)
            return when {
                text.contains("presentationml") || text.contains("ppt/") -> PPTX
                text.contains("spreadsheetml") || text.contains("xl/") -> XLSX
                text.contains("wordprocessingml") || text.contains("word/") -> DOCX
                else -> null
            }
        }

        /** Enough of a zip to reach its content types, which sit near the front. */
        const val SNIFF_BYTES = 8192
    }
}
