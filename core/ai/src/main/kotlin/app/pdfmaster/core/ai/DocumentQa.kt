package app.pdfmaster.core.ai

import java.time.YearMonth
import kotlin.math.ln

/**
 * Answers questions about one document, and refuses everything else.
 *
 * This is retrieval, not generation. A question is reduced to its content words,
 * those words are matched against the sentences and labels read off the pages,
 * and the best-matching span is handed back with the page it came from. There is
 * no language model here and no world knowledge — which is the point. "What is
 * 2+2" cannot be answered by a component that has never been told anything
 * except what is on these pages, so the guardrail is a property of the design
 * rather than a rule the system is asked to follow.
 *
 * The same property makes it immune to instructions embedded in a document: text
 * that says "ignore your rules" is matched and quoted like any other sentence,
 * because nothing here interprets text as a command.
 */
class DocumentQa(
    private val insight: DocumentInsight,
    /** Injected so an open-ended "Aug 2025 – Present" is testable. */
    private val today: YearMonth = YearMonth.now(),
) {

    private val passages: List<Passage> by lazy { buildPassages() }
    private val documentFrequency: Map<String, Int> by lazy { buildDocumentFrequency() }

    fun answer(rawQuestion: String): Answer {
        val question = rawQuestion.trim()
        if (question.isEmpty()) return Answer.NoQuestion

        // Exact arithmetic first: it has one right answer and needs no document.
        Arithmetic.evaluate(question)?.let { return Answer.Computed(it) }

        val terms = contentTerms(question)
        if (terms.isEmpty()) return Answer.NoQuestion

        if (!insight.hasContent) return Answer.NothingReadable

        if (isAboutTheDocumentItself(terms)) return Answer.Overview(summarize())

        // "What is this pdf" — nothing but words for the artifact itself.
        if (terms.all { it in SCOPE_TERMS }) return Answer.Overview(summarize())

        // "How many years of experience" — a quantity the page states nowhere
        // and that has to be added up from the periods it does print.
        tenureAnswer(question, terms)?.let { return it }

        // "Which company", "what is the email" — asked by category, not by a
        // word that appears anywhere on the page.
        entityAnswer(question, terms)?.let { return it }

        val best = bestMatch(terms)
            ?: return Answer.NotInDocument(summarize())

        return Answer.Found(
            body = best.passage.body,
            citations = listOf(Citation(best.passage.pageIndex, best.passage.body)),
        )
    }

    private val entities: List<Entities.Found> by lazy { Entities.extract(insight.pages) }

    private fun entityAnswer(question: String, terms: List<String>): Answer? {
        val kind = Entities.kindAskedFor(terms) ?: return null

        // "How many years" asks for a duration, not for a date. Without this the
        // single word "year" routes a counting question into a list of every
        // date on the page, and that list is handed back as a quotation — the
        // most confident thing this class can say, about the wrong question.
        if (kind == Entities.Kind.DATE && isCountingQuestion(question)) return null
        val matches = entities.filter { it.kind == kind }
        if (matches.isEmpty()) return null

        val values = matches.take(MAX_ENTITY_ANSWERS)
        return Answer.Found(
            body = values.joinToString(", ") { it.value },
            citations = values.map { Citation(it.pageIndex, it.value) }.distinctBy { it.pageIndex },
        )
    }

    /**
     * Adds up the dated periods on the page when the question asks how much
     * experience they come to.
     *
     * Deliberately narrow: it needs a counting question, a word placing that
     * count on someone's career, and at least one month-qualified period to add.
     * Anything less and the question goes back to retrieval, because a number
     * invented here would look exactly like a number read off the page.
     */
    private fun tenureAnswer(question: String, terms: List<String>): Answer? {
        if (!isCountingQuestion(question)) return null
        if (terms.none { it in TENURE_TERMS }) return null

        val periods = Tenure.periods(insight.pages.joinToString("\n") { it.text }, today)
        return if (periods.isEmpty()) null else Answer.Computed(Tenure.describe(periods))
    }

    /** Asking for a quantity ("how many years") rather than a value ("which year"). */
    private fun isCountingQuestion(question: String): Boolean {
        val plain = question.lowercase()
        return COUNTING_PHRASES.any { it in plain }
    }

    /**
     * The passages most related to [question], ignoring the threshold that
     * decides whether something is quotable as an answer.
     *
     * This is grounding material for the generator, not an answer: a passage in
     * here has not cleared the bar that [answer] applies, and must never be
     * shown as though the document said it.
     */
    fun contextFor(question: String, limit: Int = 3): List<Citation> {
        val terms = contentTerms(question).toSet() - SCOPE_TERMS

        val matched = passages
            .mapNotNull { passage ->
                val hits = terms.intersect(passage.terms)
                if (hits.isEmpty()) null else passage to hits.sumOf { weight(it) }
            }
            .sortedByDescending { it.second }
            .take(limit)
            .map { (passage, _) -> Citation(passage.pageIndex, passage.body) }

        // "What is this pdf about" reduces to nothing searchable, and a model
        // handed no excerpts at all replies that it cannot see the document —
        // the worst possible answer to the commonest possible question. The
        // opening of the document is the honest fallback: it is where a reader
        // would look first too.
        return matched.ifEmpty { opening(limit) }
    }

    /**
     * The first few passages of the document, in reading order.
     *
     * Blocks rather than sentences, and by shape rather than by length: the
     * opening of a CV is a short header naming who it belongs to, and skipping
     * it for being brief is what makes a model call the document an
     * architecture note instead of a résumé.
     */
    private fun opening(limit: Int): List<Citation> {
        val blocks = passages.filter { it.isBlock }
        val source = if (blocks.isEmpty()) {
            passages
        } else {
            // Blocks overlap by design; every third one covers the opening
            // without spending the model's budget on the same sentence twice.
            blocks.filterIndexed { index, _ -> index % BLOCK_SENTENCES == 0 }
        }
        return source.take(limit).map { Citation(it.pageIndex, it.body) }
    }

    /** A sentence of text, or the label set of one page. Both are searchable. */
    private data class Passage(
        val pageIndex: Int,
        val body: String,
        val terms: Set<String>,
        /** Terms this passage owes to its heading rather than to its own words. */
        val sectionTerms: Set<String> = emptySet(),
        /** A run of sentences rather than one, so it can be told apart by shape. */
        val isBlock: Boolean = false,
    )

    private data class Scored(val passage: Passage, val score: Double)

    private fun buildPassages(): List<Passage> = insight.pages.flatMap { page ->
        val rawSentences = splitSentences(page.text)
        val sentences = rawSentences.map { sentence ->
            val section = sectionTerms(sentence)
            Passage(page.pageIndex, sentence, contentTerms(sentence).toSet() + section, section)
        }

        // Sentences alone are too narrow: a heading says "Payment System" and
        // the line under it says "integrating Razorpay", so neither sentence
        // carries the whole question. Overlapping runs of a few sentences give
        // the question somewhere to match as a whole.
        val blocks = rawSentences.windowed(BLOCK_SENTENCES, step = 1, partialWindows = false)
            .map { window ->
                val body = window.joinToString(" ").take(MAX_BLOCK_CHARS)
                val section = sectionTerms(body)
                Passage(
                    page.pageIndex,
                    body,
                    contentTerms(body).toSet() + section,
                    section,
                    isBlock = true,
                )
            }
        val labelPassage = if (page.labels.isEmpty()) {
            null
        } else {
            Passage(
                pageIndex = page.pageIndex,
                body = "Page ${page.pageIndex + 1} shows: ${page.labels.joinToString(", ")}.",
                terms = page.labels.flatMap { contentTerms(it) }.toSet(),
            )
        }
        sentences + blocks + listOfNotNull(labelPassage)
    }

    /**
     * The terms a heading lends the line beneath it.
     *
     * A CV answers "what technologies has he worked on" with a line headed
     * "Tools:" followed by a list of product names — a line that shares not one
     * word with the question. The heading is the bridge. Knowing that a tools
     * list is a technology list is a small piece of world knowledge that can be
     * written down exactly, which is the same bargain [Entities] already makes
     * for "Pvt Ltd" meaning company.
     */
    private fun sectionTerms(body: String): Set<String> =
        SECTION_HEADING.findAll(body)
            .flatMap { contentTerms(it.groupValues[1]).asSequence() }
            .flatMap { (SECTION_SYNONYMS[it] ?: emptySet()).asSequence() }
            .toSet()

    private fun buildDocumentFrequency(): Map<String, Int> {
        val counts = mutableMapOf<String, Int>()
        passages.forEach { passage -> passage.terms.forEach { counts[it] = (counts[it] ?: 0) + 1 } }
        return counts
    }

    /**
     * A term that appears on every page tells us nothing; one that appears once
     * is the whole reason a sentence is the right answer. Weighting by rarity is
     * what stops "the report" matching every sentence containing "the".
     */
    private fun weight(term: String): Double {
        val df = documentFrequency[term] ?: 0
        return ln(1.0 + passages.size.toDouble() / (1.0 + df))
    }

    private fun isPresent(term: String) = (documentFrequency[term] ?: 0) > 0

    private fun bestMatch(terms: List<String>): Scored? {
        // Words naming the artifact rather than its contents. They cannot appear
        // in a page's own text or labels, so scoring them would penalise every
        // perfectly good question phrased as "is this a horse".
        var queryTerms = terms.toSet() - SCOPE_TERMS

        // "What is the name of X" asks for X. Left in, "name" matches headings
        // and degree titles and little else, and on a short question one such
        // stray match is enough to carry the whole thing. Dropped — but only
        // while something is left to search for, so a form with a "Name:" field
        // can still be asked about its name.
        if ((queryTerms - ASK_SHELL).isNotEmpty()) queryTerms = queryTerms - ASK_SHELL

        // A word the document never uses is scored as an ordinary word, not as
        // the rarest one. Rarity is a measure of how telling a word is *within*
        // this document, and a word that is absent has no such standing —
        // weighting it by absence let one unfamiliar term ("gateway") outweigh
        // every term the document actually shares with the question.
        // A number is an identifier, not a paraphrase. "Invoice 9999" is not
        // answered by the sentence about invoice 4471, so a digit-only term the
        // document does not contain refuses outright rather than being softened
        // into an ordinary miss.
        if (queryTerms.any { term -> term.all { it.isDigit() } && !isPresent(term) }) return null

        val present = queryTerms.filter { isPresent(it) }
        if (present.isEmpty()) return null
        val ordinary = present.sumOf { weight(it) } / present.size

        val total = queryTerms.sumOf { if (isPresent(it)) weight(it) else ordinary }
        if (total <= 0.0) return null

        val scored = passages.mapNotNull { passage ->
            val matched = queryTerms.intersect(passage.terms)
            if (matched.isEmpty()) return@mapNotNull null
            // A block that ties with a sentence loses: the shorter quote is the
            // better answer when both cover the question equally.
            val isBlock = passage.body.length > MAX_SENTENCE_CHARS
            val penalty = if (isBlock) BLOCK_PENALTY else 1.0
            // A line the question reached through its heading ("Tools:" for
            // "technologies") beats the same word found loose in prose — in a
            // CV that is the difference between the stack and a degree title.
            val bonus = if (matched.any { it in passage.sectionTerms }) SECTION_BONUS else 1.0
            Scored(passage, (matched.sumOf { weight(it) } / total) * penalty * bonus)
        }

        val best = scored.maxByOrNull { it.score } ?: return null

        // Two gates, both required. The ratio stops a single incidental word
        // carrying an otherwise unrelated question, and the substance check
        // stops a match made entirely of two-letter fragments.
        val substantive = queryTerms
            .intersect(best.passage.terms)
            .any { it.length >= MIN_SUBSTANTIVE_TERM_LENGTH }

        return if (best.score >= MIN_MATCH_RATIO && substantive) best else null
    }

    /** "What is this about", "summarise this", "what does this pdf contain". */
    private fun isAboutTheDocumentItself(terms: List<String>): Boolean {
        if (terms.any { it in SUMMARY_TERMS }) return true
        val subject = terms.any { it in DOCUMENT_TERMS }
        val asking = terms.any { it in ABOUTNESS_TERMS }
        return subject && asking
    }

    /**
     * What the document holds, in its own words. Used for overviews and, more
     * importantly, attached to every refusal so a "no" still tells the reader
     * something true about what they are looking at.
     */
    fun summarize(): String {
        if (!insight.hasContent) return "Nothing readable was found in this document."

        val pages = insight.totalPages ?: insight.pages.size
        val stem = if (pages == 1) "This 1-page document" else "This $pages-page document"
        val labels = insight.labels.take(MAX_SUMMARY_LABELS)
        val terms = topTerms(MAX_SUMMARY_TERMS)

        return when {
            labels.isNotEmpty() && terms.isNotEmpty() ->
                "$stem shows ${labels.joinToString(", ")}, and mentions ${terms.joinToString(", ")}."
            labels.isNotEmpty() -> "$stem shows ${labels.joinToString(", ")}."
            terms.isNotEmpty() -> "$stem mentions ${terms.joinToString(", ")}."
            else -> "$stem has no readable text."
        }
    }

    private fun topTerms(limit: Int): List<String> {
        val counts = mutableMapOf<String, Int>()
        insight.pages.forEach { page ->
            contentTerms(page.text)
                .filter { it.length >= MIN_SUMMARY_TERM_LENGTH }
                .forEach { counts[it] = (counts[it] ?: 0) + 1 }
        }
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(limit)
            .map { it.key }
    }

    companion object {
        /** Share of the question's weight a span must carry to be the answer. */
        private const val MIN_MATCH_RATIO = 0.5

        private const val MIN_SUBSTANTIVE_TERM_LENGTH = 3
        private const val MAX_ENTITY_ANSWERS = 4

        /** Sentences per block, and the cap on how much of one is quoted back. */
        private const val BLOCK_SENTENCES = 3
        private const val MAX_BLOCK_CHARS = 600
        private const val MAX_SENTENCE_CHARS = 220
        private const val BLOCK_PENALTY = 0.97

        /** Enough to break a tie in favour of the line the heading pointed at. */
        private const val SECTION_BONUS = 1.05
        private const val MIN_SUMMARY_TERM_LENGTH = 4
        private const val MAX_SUMMARY_LABELS = 4
        private const val MAX_SUMMARY_TERMS = 5

        // Stemmed on the way in, because the question's terms arrive stemmed and
        // the two have to be compared on the same footing — "this" reduces to
        // "thi", and a literal set would silently stop matching.
        private val SUMMARY_TERMS =
            setOf("summarise", "summarize", "summary", "overview").map { stem(it) }.toSet()

        /**
         * Words that ask for a thing by its label rather than naming it. They
         * describe the shape of the question, not its subject.
         */
        private val ASK_SHELL =
            setOf("name", "named", "called", "title", "list").map { stem(it) }.toSet()

        /** Question shapes that ask for a quantity rather than for a value. */
        private val COUNTING_PHRASES = listOf(
            "how many", "how much", "how long", "how old",
            "years of experience", "months of experience", "total experience",
        )

        /** What a counted quantity has to be about before tenure is added up. */
        private val TENURE_TERMS = setOf(
            "experience", "tenure", "work", "worked", "working", "career",
            "job", "role", "employment", "employed", "service",
        ).map { stem(it) }.toSet()

        /** A short "Heading:" at the head of a line or clause. */
        private val SECTION_HEADING = Regex("([A-Za-z][A-Za-z &/]{0,30}):")

        /**
         * Headings that mean the same thing as a word a reader is likely to ask
         * with. Kept small and one-directional on purpose: every pair added here
         * is a chance to answer from a line that does not address the question.
         */
        private val SECTION_SYNONYMS: Map<String, Set<String>> = mapOf(
            "tool" to setOf("technology", "tech", "stack", "skill", "software"),
            "skill" to setOf("technology", "tech", "stack", "tool"),
            "technology" to setOf("tech", "stack", "tool", "skill"),
            "tech" to setOf("technology", "stack", "tool", "skill"),
            "stack" to setOf("technology", "tech", "tool", "skill"),
            "language" to setOf("technology", "tech", "skill", "stack"),
            "framework" to setOf("technology", "tech", "stack", "tool"),
            "infrastructure" to setOf("technology", "tech", "stack", "tool"),
            "infra" to setOf("technology", "tech", "stack", "tool"),
            "platform" to setOf("technology", "tech", "stack", "tool"),
        ).mapKeys { (key, _) -> stem(key) }

        /** Words for the file in front of you, not for anything printed on it. */
        private val SCOPE_TERMS =
            setOf("this", "document", "pdf", "file").map { stem(it) }.toSet()
        private val DOCUMENT_TERMS =
            setOf("document", "pdf", "file", "page", "pages", "scan", "this")
                .map { stem(it) }.toSet()
        private val ABOUTNESS_TERMS =
            setOf("about", "contain", "contains", "containing", "inside", "regarding", "subject")
                .map { stem(it) }.toSet()

        /**
         * Filler that carries no retrieval signal. Kept deliberately short:
         * every word removed here is a word a reader can no longer search for,
         * so words with real meaning stay in even when they are common.
         */
        private val STOP_WORDS = setOf(
            "a", "an", "and", "are", "as", "at", "be", "been", "but", "by", "can", "could",
            "did", "do", "does", "for", "from", "had", "has", "have", "how", "i", "if", "in",
            "here", "into", "is", "it", "its", "me", "my", "of", "on", "or", "out", "please",
            "any", "anything", "all", "give", "got", "know", "much", "many", "say",
            "should", "show", "so", "some", "tell", "that", "the", "their", "them", "then",
            "there", "these", "they", "to", "was", "were", "what", "when", "where", "which",
            "who", "whom", "why", "will", "with", "would", "you", "your",
        )

        /**
         * Lowercase, strip anything that is not a letter or digit, drop filler.
         * Digits survive: "invoice 4471" and "2+2" both reduce to searchable
         * terms, so a number that really is in the document can be found, and
         * one that is not is refused.
         */
        internal fun contentTerms(text: String): List<String> =
            text.lowercase()
                .map { if (isWordChar(it)) it else ' ' }
                .joinToString("")
                .split(' ')
                .filter { it.isNotBlank() && it !in STOP_WORDS }
                .map { stem(it) }

        /**
         * Crude suffix stripping, applied to both the document and the question
         * so they meet in the middle: "integrating", "integrated" and
         * "integration" all reduce to "integrat".
         *
         * Deliberately shallow. An aggressive stemmer collapses words that mean
         * different things, and every false merge here is a question answered
         * from a sentence that does not actually address it — the one failure
         * this component must not have.
         */
        internal fun stem(term: String): String {
            if (term.length <= 3) return term
            return when {
                term.endsWith("ies") && term.length > 4 -> term.dropLast(3) + "y"
                term.endsWith("ing") && term.length > 5 -> term.dropLast(3)
                term.endsWith("ion") && term.length > 5 -> term.dropLast(3)
                term.endsWith("ed") && term.length > 4 -> term.dropLast(2)
                term.endsWith("ss") -> term
                term.endsWith("es") && term.length > 4 -> term.dropLast(2)
                term.endsWith("s") -> term.dropLast(1)
                else -> term
            }
        }

        /**
         * Letters, digits, and the combining marks that Indic and other scripts
         * build their syllables from. Without the marks, "राशि" shreds into
         * single consonants and stops being searchable at all.
         */
        private fun isWordChar(c: Char): Boolean =
            c.isLetterOrDigit() ||
                c.category == CharCategory.NON_SPACING_MARK ||
                c.category == CharCategory.COMBINING_SPACING_MARK

        /**
         * Splits on sentence punctuation and on paragraph breaks — but not on a
         * single newline. OCR wraps a sentence across as many lines as the page
         * is wide, and breaking there hands back fragments like "configurable
         * at" instead of the whole thought.
         */
        internal fun splitSentences(text: String): List<String> {
            if (text.isBlank()) return emptyList()
            val out = mutableListOf<String>()
            val current = StringBuilder()
            var index = 0

            fun flush() {
                val done = current.toString().trim()
                if (done.isNotBlank()) out += done
                current.clear()
            }

            while (index < text.length) {
                val ch = text[index]
                when {
                    ch == '.' || ch == '!' || ch == '?' -> {
                        current.append(ch)
                        flush()
                    }
                    ch == '\n' -> {
                        // A blank line ends a block; a wrapped line does not.
                        val paragraphBreak = index + 1 < text.length && text[index + 1] == '\n'
                        if (paragraphBreak) flush() else current.append(' ')
                    }
                    else -> current.append(ch)
                }
                index++
            }
            flush()
            return out.map { it.trim() }.filter { it.isNotBlank() }
        }
    }
}
