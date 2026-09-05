package app.pdfmaster.feature.reader

import app.pdfmaster.core.ai.Answer
import app.pdfmaster.core.ai.Citation

/** One turn in the panel. Questions are the reader's; answers come from the document. */
internal sealed interface Turn {
    data class Question(val text: String) : Turn

    data class Reply(
        val text: String,
        val citations: List<Citation> = emptyList(),
        /** Refusals are styled differently, so the reader can see the difference. */
        val refused: Boolean = false,
        /** Written by the model rather than quoted; labelled in the panel. */
        val generated: Boolean = false,
    ) : Turn
}

internal data class AskUiState(
    val open: Boolean = false,
    /** The model is composing an answer; the exact layers already declined. */
    val thinking: Boolean = false,
    val analyzing: Boolean = false,
    val analyzedPages: Int = 0,
    val totalPages: Int = 0,
    val ready: Boolean = false,
    val truncated: Boolean = false,
    val turns: List<Turn> = emptyList(),
)

/**
 * Turns an [Answer] into the words shown in the panel.
 *
 * Kept apart from the engine and from Compose so the exact wording of a refusal
 * is a testable decision rather than a string buried in a composable. Every
 * branch either quotes the document or says plainly that it cannot.
 */
internal object AnswerPhrasing {

    fun toReply(answer: Answer): Turn.Reply = when (answer) {
        is Answer.Found -> Turn.Reply(text = answer.body, citations = answer.citations)

        is Answer.Overview -> Turn.Reply(text = answer.summary)

        // Marked as not coming from the document. The panel's whole credibility
        // rests on a reader being able to tell where an answer came from, so an
        // answer produced outside the pages says so on its face.
        is Answer.Computed -> Turn.Reply(text = "${answer.text}\n\n$COMPUTED_TAIL")

        // Never dressed up as a quote. A reader must be able to tell a sentence
        // lifted off the page from one a small model composed.
        is Answer.Generated -> Turn.Reply(
            text = "${answer.text}\n\n$GENERATED_TAIL",
            citations = answer.citations,
            generated = true,
        )

        is Answer.NotInDocument -> Turn.Reply(
            text = "That isn't in this document. $NOT_IN_DOCUMENT_TAIL\n\n${answer.summary}",
            refused = true,
        )

        Answer.NothingReadable -> Turn.Reply(
            text = "I couldn't read anything from these pages — no text and nothing " +
                "recognisable in the images. I can only answer from what's in the document.",
            refused = true,
        )

        Answer.NotReady -> Turn.Reply(
            text = "Still reading this document. Ask again in a moment.",
            refused = true,
        )

        Answer.NoQuestion -> Turn.Reply(
            text = "Ask something about this document — a word, a number, or what a page says.",
            refused = true,
        )
    }

    /**
     * States the boundary out loud. The panel answers from this document only,
     * so a reader is never left guessing whether a "no" means "not here" or
     * "not allowed".
     */
    private const val GENERATED_TAIL =
        "Written by the on-device model, not quoted from this document — it can be wrong."

    private const val COMPUTED_TAIL =
        "That's arithmetic I worked out — it isn't from this document."

    private const val NOT_IN_DOCUMENT_TAIL =
        "I only answer from what's on these pages, so I can't answer it from anywhere else."
}
