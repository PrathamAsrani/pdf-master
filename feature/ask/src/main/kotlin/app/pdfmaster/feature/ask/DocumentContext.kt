package app.pdfmaster.feature.ask

/**
 * The part of a document sent along with a question.
 *
 * A document that fits in [budget] goes whole, with page markers, so the model
 * can cite where it found an answer. A longer one is cut into passages and the
 * ones sharing the most words with the question go, in page order — plus the
 * first passage, because the parties and the subject are usually named there.
 */
internal object DocumentContext {

    const val DEFAULT_BUDGET = 60_000
    private const val PASSAGE = 1_500

    fun build(pages: List<String>, question: String, budget: Int = DEFAULT_BUDGET): String {
        val passages = pages.flatMapIndexed { index, text ->
            text.chunked(PASSAGE).filter { it.isNotBlank() }.map { Passage(index + 1, it) }
        }
        if (passages.sumOf { it.text.length } <= budget) return render(passages)

        val terms = termsOf(question)
        val ranked = passages.withIndex()
            .sortedByDescending { (i, p) -> if (i == 0) Int.MAX_VALUE else score(p.text, terms) }
        val chosen = mutableListOf<IndexedValue<Passage>>()
        var used = 0
        for (candidate in ranked) {
            if (used + candidate.value.text.length > budget) break
            chosen += candidate
            used += candidate.value.text.length
        }
        return render(chosen.sortedBy { it.index }.map { it.value })
    }

    /** Lower-cased words of three letters or more, with the usual synonyms of a few finance words. */
    fun termsOf(question: String): Set<String> {
        val words = question.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 }.toSet()
        return words + words.flatMap { SYNONYMS[it].orEmpty() }
    }

    fun score(text: String, terms: Set<String>): Int {
        val lower = text.lowercase()
        return terms.sumOf { term -> Regex(Regex.escape(term)).findAll(lower).count() }
    }

    private fun render(passages: List<Passage>): String {
        val out = StringBuilder()
        var lastPage = -1
        for (p in passages) {
            if (p.page != lastPage) {
                out.append("\n[Page ").append(p.page).append("]\n")
                lastPage = p.page
            }
            out.append(p.text)
        }
        return out.toString().trim()
    }

    private data class Passage(val page: Int, val text: String)

    // An investment document rarely uses the word the reader asks with.
    private val SECURITY = listOf(
        "security", "secured", "unsecured", "collateral", "charge", "mortgage", "pledge",
        "hypothecation", "guarantee", "guarantor", "lien", "escrow", "trustee",
    )
    private val SYNONYMS: Map<String, List<String>> = buildMap {
        SECURITY.forEach { put(it, SECURITY) }
        put("return", listOf("returns", "interest", "yield", "coupon", "rate"))
        put("interest", listOf("return", "returns", "yield", "coupon", "rate"))
        put("exit", listOf("redemption", "withdrawal", "lock", "maturity", "premature"))
        put("withdraw", listOf("redemption", "withdrawal", "lock", "maturity", "premature"))
        put("risk", listOf("risks", "default", "loss", "liability"))
        put("fees", listOf("fee", "charges", "commission", "expense", "expenses"))
    }
}
