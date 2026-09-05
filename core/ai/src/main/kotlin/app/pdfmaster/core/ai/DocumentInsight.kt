package app.pdfmaster.core.ai

import kotlinx.serialization.Serializable

/**
 * What was read off one page: the text an OCR pass recovered, and any labels a
 * classifier attached to the imagery on it.
 *
 * Both are produced entirely on this device. Nothing here is ever transmitted,
 * and nothing here is invented — a page with no legible text has empty [text],
 * not a guess at what it might have said.
 */
@Serializable
data class PageContent(
    val pageIndex: Int,
    val text: String = "",
    val labels: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = text.isBlank() && labels.isEmpty()
}

/**
 * Everything the app knows about one document, built when the reader opens it.
 *
 * This is the *only* thing questions are answered from. There is no model with
 * world knowledge behind it, which is what makes the guardrail in [DocumentQa]
 * enforceable rather than aspirational: the engine cannot answer from outside
 * the document because it has nothing else to answer from.
 */
@Serializable
data class DocumentInsight(
    val documentId: String,
    val pages: List<PageContent> = emptyList(),
    val analyzedAt: Long = 0L,
    /**
     * Pages in the document, which is not always [pages].size — analysis stops
     * after a cap so a 300-page scan does not hold the reader hostage.
     */
    val totalPages: Int? = null,
) {
    val hasContent: Boolean get() = pages.any { !it.isEmpty }

    val truncated: Boolean get() = (totalPages ?: pages.size) > pages.size

    val labels: List<String>
        get() = pages.flatMap { it.labels }.distinct()

    companion object {
        fun empty(documentId: String) = DocumentInsight(documentId)
    }
}
