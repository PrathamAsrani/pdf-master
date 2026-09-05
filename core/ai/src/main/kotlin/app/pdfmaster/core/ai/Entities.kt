package app.pdfmaster.core.ai

/**
 * Recognises the things people ask for by category rather than by name.
 *
 * "Which company is mentioned?" cannot be answered by matching words, because
 * the word "company" never appears — the document says "Bachatt (Trusave
 * Fintech Pvt Ltd)". Knowing that a run of capitalised words ending in "Pvt Ltd"
 * *is* a company is the small piece of world knowledge that closes the gap, and
 * it is knowledge that can be written down exactly rather than inferred by a
 * model that might be wrong.
 *
 * Everything returned here is lifted from the page verbatim. Nothing is
 * generated, so a wrong answer can only ever be a wrong *selection*, never an
 * invention.
 */
internal object Entities {

    enum class Kind { ORGANISATION, EMAIL, PHONE, MONEY, DATE, URL }

    data class Found(val kind: Kind, val value: String, val pageIndex: Int)

    fun extract(pages: List<PageContent>): List<Found> = pages.flatMap { page ->
        PATTERNS.flatMap { (kind, pattern) ->
            pattern.findAll(page.text)
                .map { Found(kind, it.value.trim().trim(',', ';', '.'), page.pageIndex) }
                .toList()
        }
    }.distinctBy { it.kind to it.value.lowercase() }

    /** Which category, if any, a question is asking for. */
    fun kindAskedFor(terms: List<String>): Kind? = TRIGGERS.entries
        .firstOrNull { (_, words) -> terms.any { it in words } }
        ?.key

    private val PATTERNS: List<Pair<Kind, Regex>> = listOf(
        // A capitalised run ending in a legal-entity suffix. Only strong
        // suffixes qualify: "Technologies", "Systems" and "Solutions" are
        // ordinary English and pulled "LLM Systems" out of a job title as if it
        // were a firm. A missed company is recoverable; a confident wrong one
        // is the kind of answer that stops the panel being trustworthy.
        Kind.ORGANISATION to Regex(
            "\\b(?:[A-Z][\\w&.'-]*\\s+){0,4}[A-Z][\\w&.'-]*\\s+" +
                "(?:Pvt\\.?\\s+Ltd\\.?|Private\\s+Limited|Ltd\\.?|LLP|LLC|Inc\\.?|Corp\\.?|" +
                "Corporation|GmbH|PLC)\\b",
        ),
        Kind.EMAIL to Regex("\\b[\\w.+-]+@[\\w-]+\\.[\\w.-]+\\b"),
        Kind.PHONE to Regex("(?:\\+\\d{1,3}[\\s-]?)?\\b\\d{5}[\\s-]?\\d{5}\\b|\\b\\d{10}\\b"),
        Kind.MONEY to Regex("(?:₹|Rs\\.?|INR|\\$)\\s?[\\d,]+(?:\\.\\d{1,2})?"),
        Kind.DATE to Regex(
            "\\b(?:\\d{1,2}\\s+)?(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)" +
                "[a-z]*\\.?\\s+\\d{4}\\b|\\b\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}\\b",
        ),
        Kind.URL to Regex("\\bhttps?://[\\w./#?=&-]+\\b"),
    )

    /** Stemmed, because the question's terms arrive stemmed. */
    private val TRIGGERS: Map<Kind, Set<String>> = mapOf(
        Kind.ORGANISATION to setOf("company", "compani", "organisation", "organization",
            "employer", "firm", "workplace", "companie"),
        Kind.EMAIL to setOf("email", "mail"),
        Kind.PHONE to setOf("phone", "mobile", "contact", "number"),
        Kind.MONEY to setOf("amount", "price", "cost", "total", "salary", "rupee", "fee"),
        Kind.DATE to setOf("date", "when", "year", "month"),
        Kind.URL to setOf("link", "url", "website", "site"),
    ).mapValues { (_, words) -> words.map { DocumentQa.stem(it) }.toSet() }
}
