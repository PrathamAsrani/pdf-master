package app.pdfmaster.core.ai

/** Where an answer came from. Every [Answer.Found] carries at least one. */
data class Citation(
    /** Zero-based; the UI shows `pageIndex + 1`. */
    val pageIndex: Int,
    val snippet: String,
)

/**
 * The result of asking a document a question.
 *
 * Deliberately a closed set. The UI renders each case with its own wording, and
 * there is no branch that produces free-form text of unknown provenance — the
 * body of [Found] is always a span lifted out of the document itself.
 */
sealed interface Answer {

    /**
     * Found in the document. [body] is content taken from it — a span of its
     * text, or the labels attached to its imagery. Never paraphrased, never
     * supplemented from anywhere else.
     */
    data class Found(
        val body: String,
        val citations: List<Citation>,
    ) : Answer

    /**
     * Arithmetic, evaluated exactly. The one kind of answer here that does not
     * come from the document — it comes from a parser, which cannot be wrong
     * about it the way a small language model can.
     */
    data class Computed(val text: String) : Answer

    /**
     * A description of the document, for questions like "what is this about".
     * Built only from what was read off its own pages.
     */
    data class Overview(val summary: String) : Answer

    /**
     * Written by the on-device model rather than taken from the page.
     *
     * Separate from [Found] on purpose: [Found] is a quote and can be checked
     * against the document, while this is generated text from a 135M-parameter
     * model and can be wrong. The panel labels it accordingly.
     */
    data class Generated(
        val text: String,
        val citations: List<Citation> = emptyList(),
    ) : Answer

    /**
     * The question is not answerable from this document.
     *
     * [summary] says what the document *does* hold, so the refusal is useful
     * rather than a dead end. This is the guardrail: any question the document
     * cannot support lands here, including ones the app might "know" the answer
     * to by other means.
     */
    data class NotInDocument(val summary: String) : Answer

    /** Nothing legible was recovered — a photo of a wall, or a failed scan. */
    data object NothingReadable : Answer

    /** Asked before the analysis pass finished. */
    data object NotReady : Answer

    /** Empty input, or a question with nothing in it but filler words. */
    data object NoQuestion : Answer
}
