package app.pdfmaster.core.office

import app.pdfmaster.core.model.DocBlock
import app.pdfmaster.core.model.ParagraphStyle
import app.pdfmaster.core.model.RichDocument
import app.pdfmaster.core.model.TextAlignment
import kotlin.math.min

/** How closely a written document still resembles the one it was made from. */
data class AuditScore(
    val text: Float,
    val structure: Float,
    val formatting: Float,
) {
    /**
     * Text is weighted hardest: a document that lost words is wrong in a way no
     * amount of tidy layout redeems, while a heading that came back as body text
     * is a blemish on something still usable.
     */
    val overall: Float get() = text * 0.6f + structure * 0.25f + formatting * 0.15f

    val percent: Int get() = (overall * 100f).toInt()
}

/**
 * Checks a conversion against itself, and tidies the result when it falls short.
 *
 * The converter writes a .docx from a model it built by reading a PDF. Nothing
 * so far has confirmed that the file it wrote still *says* that model — a
 * mistake in the writer, or a structure Word's XML cannot express, would go out
 * of the door unnoticed. So the finished file is read back with the reader and
 * compared with what went in.
 *
 * When the two disagree, the answer is not to fail: the user still wants their
 * document. [polish] is applied to every conversion regardless, and a poor score
 * triggers [simplify], which trades the source's exact measurements for plain,
 * consistent structure — a document that is unmistakably tidy rather than one
 * that is a bad tracing of the original.
 */
object ConversionAudit {

    /** Below this the layout is rebuilt on simpler rules. */
    const val ACCEPTABLE = 0.90f

    fun compare(source: RichDocument, roundTripped: RichDocument): AuditScore {
        val before = source.words()
        val after = roundTripped.words()

        val text = if (before.isEmpty()) 1f else {
            // Multiset overlap: word order survives a round trip, but counting
            // it would punish a paragraph that merely rejoined differently.
            val counts = HashMap<String, Int>()
            before.forEach { counts[it] = (counts[it] ?: 0) + 1 }
            var kept = 0
            for (word in after) {
                val left = counts[word] ?: 0
                if (left > 0) {
                    counts[word] = left - 1
                    kept++
                }
            }
            kept.toFloat() / before.size
        }

        val structure = ratio(source.paragraphs(), roundTripped.paragraphs()) * 0.5f +
            ratio(source.headings(), roundTripped.headings()) * 0.25f +
            ratio(source.listItems(), roundTripped.listItems()) * 0.25f

        val formatting = ratio(source.bolds(), roundTripped.bolds()) * 0.5f +
            ratio(source.sized(), roundTripped.sized()) * 0.5f

        return AuditScore(
            text = text.coerceIn(0f, 1f),
            structure = structure.coerceIn(0f, 1f),
            formatting = formatting.coerceIn(0f, 1f),
        )
    }

    /**
     * The tidying every conversion gets.
     *
     * None of this changes what the document says; it makes what it says
     * consistent. A page is measured to the point, and carrying every one of
     * those measurements across gives a document with forty different indents
     * and no two paragraphs spaced alike.
     */
    fun polish(document: RichDocument): RichDocument {
        val blocks = mutableListOf<DocBlock>()
        var lastWasBlank = false

        for (block in document.blocks) {
            when (block) {
                is DocBlock.Text -> {
                    if (block.isBlank) {
                        // One blank line of separation is spacing; three is a gap
                        // the layout should have expressed as spacing instead.
                        if (!lastWasBlank && blocks.isNotEmpty()) blocks += block
                        lastWasBlank = true
                        continue
                    }
                    lastWasBlank = false
                    blocks += block.copy(
                        // A list item is never centred and never right-aligned:
                        // its marker defines its left edge.
                        alignment = if (block.style.isList) TextAlignment.START else block.alignment,
                        spaceBeforePt = spacingFor(block),
                        spaceAfterPt = 0f,
                    )
                }
                else -> {
                    lastWasBlank = false
                    blocks += block
                }
            }
        }

        // Nothing useful ever starts or ends with empty paragraphs.
        while (blocks.firstOrNull().let { it is DocBlock.Text && it.isBlank }) blocks.removeAt(0)
        while (blocks.lastOrNull().let { it is DocBlock.Text && it.isBlank }) {
            blocks.removeAt(blocks.size - 1)
        }

        return document.copy(blocks = blocks)
    }

    /**
     * The fallback when the audit is poor: keep the words and the outline, drop
     * every measurement. Indents come from list level alone, spacing from the
     * paragraph's kind, and nothing is centred or tab-aligned. The result no
     * longer traces the original page, and it is reliably a tidy document.
     */
    fun simplify(document: RichDocument): RichDocument = document.copy(
        blocks = document.blocks.map { block ->
            if (block !is DocBlock.Text) block else block.copy(
                alignment = TextAlignment.START,
                indentPt = 0f,
                hangingIndentPt = 0f,
                hasRightTab = false,
                spaceBeforePt = spacingFor(block),
                spaceAfterPt = 0f,
                runs = block.runs.map { it.copy(text = it.text.replace('\t', ' ')) },
            )
        },
    )

    private fun spacingFor(block: DocBlock.Text): Float = when {
        block.style == ParagraphStyle.TITLE -> 0f
        block.style.isHeading -> 10f
        block.style.isList -> 0f
        else -> 4f
    }

    private fun ratio(a: Int, b: Int): Float {
        if (a == 0 && b == 0) return 1f
        if (a == 0 || b == 0) return 0f
        return min(a, b).toFloat() / maxOf(a, b)
    }

    private fun RichDocument.words(): List<String> =
        plainText.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }

    private fun RichDocument.paragraphs(): Int =
        blocks.count { it is DocBlock.Text && !it.isBlank }

    private fun RichDocument.headings(): Int =
        blocks.count { it is DocBlock.Text && it.style.isHeading }

    private fun RichDocument.listItems(): Int =
        blocks.count { it is DocBlock.Text && it.style.isList }

    private fun RichDocument.bolds(): Int =
        blocks.filterIsInstance<DocBlock.Text>().sumOf { block -> block.runs.count { it.bold } }

    private fun RichDocument.sized(): Int =
        blocks.filterIsInstance<DocBlock.Text>()
            .flatMap { it.runs }
            .map { (it.sizePt * 2f).toInt() }
            .distinct()
            .count { it > 0 }
}
