package app.pdfmaster.core.ai

import android.content.Context
import java.io.File

/**
 * One question set and one document, shared by both bench runners so a
 * MediaPipe model and a LiteRT-LM model are asked exactly the same things about
 * exactly the same pages.
 *
 * The questions are the ones a reader actually types at a CV — broad ones the
 * document answers only by being read as a whole. They are here because they
 * are the ones the panel gets wrong, and most of them get wrong *without ever
 * reaching the model*: the exact layers answer first, and a better model cannot
 * fix an answer it is never asked for.
 */
internal object BenchQuestions {

    val ASK = listOf(
        "what is the pdf all about?",
        "how many years of experience candidate holds?",
        "on what technologies candidates has worked?",
        "what is the name of technology?",
    )

    /**
     * The document under test, pushed alongside the weights:
     *
     *   adb push resume.txt /sdcard/Android/data/app.pdfmaster.core.ai.test/files/doc.txt
     *
     * Text rather than a PDF because the bench is about the answering pipeline,
     * not about OCR — the page text is what [DocumentQa] would receive either way.
     */
    fun documentQa(context: Context): DocumentQa? {
        val file = File(context.getExternalFilesDir(null), "doc.txt")
        if (!file.exists() || file.length() == 0L) return null
        return DocumentQa(
            DocumentInsight(
                documentId = "bench",
                pages = listOf(PageContent(pageIndex = 0, text = file.readText())),
                totalPages = 1,
            ),
        )
    }

    /** What the panel renders today, before any model is consulted. */
    fun describe(answer: Answer): String = when (answer) {
        is Answer.Found -> "FOUND (quoted as the document's own words): " + answer.body
        is Answer.Overview -> "OVERVIEW: " + answer.summary
        is Answer.Computed -> "COMPUTED: " + answer.text
        is Answer.Generated -> "GENERATED: " + answer.text
        is Answer.NotInDocument -> "REFUSED -> model consulted. Refusal text: " + answer.summary
        else -> answer::class.simpleName ?: "?"
    }
}
