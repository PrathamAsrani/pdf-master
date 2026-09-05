package app.pdfmaster.core.ai

import android.content.Context

/**
 * Drives one bench pass over [BenchQuestions.ASK], whichever runtime is doing
 * the generating.
 *
 * Each question is run twice on purpose. First as shipped — through
 * [DocumentQa], which is what the reader actually sees, and which for most of
 * these questions never consults a model at all. Then with the model forced,
 * on the same excerpts the panel would have handed it. The gap between the two
 * is the point: it separates "the model is weak" from "the model was never
 * asked".
 */
internal object BenchRun {

    fun run(
        context: Context,
        say: (String) -> Unit,
        generate: (String) -> String?,
    ) {
        val qa = BenchQuestions.documentQa(context)
        if (qa == null) {
            say("NO DOCUMENT: push doc.txt to ${context.getExternalFilesDir(null)}")
            return
        }

        BenchQuestions.ASK.forEach { question ->
            val exact = qa.answer(question)
            val excerpts = qa.contextFor(question)

            say("Q $question")
            say("TERMS ${DocumentQa.contentTerms(question)}")
            say("SHIPPED ${BenchQuestions.describe(exact)}")
            // Mirrors ReaderViewModel.ask: a refusal or an overview reaches the
            // model, everything else was answered exactly.
            val consulted = exact is Answer.NotInDocument || exact is Answer.Overview
            say("CONSULTED $consulted")
            say("EXCERPTS ${excerpts.size}")
            excerpts.forEachIndexed { i, c -> say("  [$i] ${c.snippet.take(220)}") }

            val start = System.currentTimeMillis()
            val raw = generate(ReplyText.buildPrompt(question, excerpts.map { it.snippet }))
            val elapsed = System.currentTimeMillis() - start

            if (raw == null) {
                say("MODEL failed")
            } else {
                val shown = ReplyText.trimToWholeSentences(
                    ReplyText.stopAtRepetition(ReplyText.stopAtTurnEnd(raw.trim())),
                )
                say("MODEL ${elapsed} ms, ${raw.length} raw chars")
                say("FORCED ${shown.ifBlank { "(nothing survived post-processing)" }}")
            }
            say("----")
        }
    }
}
