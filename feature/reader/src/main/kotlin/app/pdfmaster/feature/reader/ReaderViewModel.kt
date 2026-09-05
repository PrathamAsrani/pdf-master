package app.pdfmaster.feature.reader

import android.graphics.Bitmap
import android.util.LruCache
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pdfmaster.core.ai.Answer
import app.pdfmaster.core.ai.DocumentQa
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.model.PdfFile
import app.pdfmaster.core.pdf.PdfPageRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class ReaderUiState(
    val document: PdfFile? = null,
    val pageCount: Int = 0,
    val initialPage: Int = 0,
    val loading: Boolean = true,
    val failed: Boolean = false,
)

/**
 * Owns the open PDF for as long as the reader is on screen. The descriptor stays
 * open so a page turn is a render, not a re-open — that is what makes the
 * "opens instantly" claim true after the first page.
 */
internal class ReaderViewModel(
    private val container: AppContainer,
    private val documentId: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    private val _askState = MutableStateFlow(AskUiState())
    val askState: StateFlow<AskUiState> = _askState.asStateFlow()

    /** Built once the on-device pass finishes; null until then. */
    private var qa: DocumentQa? = null

    private var renderer: PdfPageRenderer? = null
    private val rendererLock = Mutex()

    /** Rendered pages, capped by bytes — a long document must not grow the heap without bound. */
    private val pageCache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 6).coerceAtMost(64L * 1024 * 1024).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    init {
        viewModelScope.launch {
            val document = container.documents.byId(documentId)
            if (document == null) {
                _uiState.value = ReaderUiState(loading = false, failed = true)
                return@launch
            }
            val opened = container.documents.openRenderer(document)
            if (opened == null) {
                _uiState.value = ReaderUiState(document = document, loading = false, failed = true)
                return@launch
            }
            rendererLock.withLock { renderer = opened }
            val count = withContext(Dispatchers.IO) { opened.pageCount }
            _uiState.value = ReaderUiState(
                document = document,
                pageCount = count,
                initialPage = document.lastReadPage.coerceIn(0, (count - 1).coerceAtLeast(0)),
                loading = false,
                failed = count == 0,
            )
            if (count > 0) analyze(document)
        }
    }

    suspend fun page(index: Int, widthPx: Int): Bitmap? {
        val key = "$index@$widthPx"
        pageCache.get(key)?.let { return it }
        val active = rendererLock.withLock { renderer } ?: return null
        return withContext(Dispatchers.IO) {
            active.renderPage(index, widthPx)?.also { pageCache.put(key, it) }
        }
    }

    // ---- the ask-this-document panel ------------------------------------

    /**
     * Reads the document on this device. Started when the reader opens, so the
     * panel is usually ready by the time anyone taps the button — and cancelled
     * with the ViewModel if they leave first.
     */
    private fun analyze(document: PdfFile) {
        viewModelScope.launch {
            container.insights.cached(document.id)?.let { cached ->
                qa = DocumentQa(cached)
                _askState.value = _askState.value.copy(
                    analyzing = false,
                    ready = true,
                    truncated = cached.truncated,
                )
                return@launch
            }

            _askState.value = _askState.value.copy(analyzing = true)
            val insight = container.insights.analyze(document) { analyzed, total ->
                _askState.value = _askState.value.copy(analyzedPages = analyzed, totalPages = total)
            }
            qa = DocumentQa(insight)
            _askState.value = _askState.value.copy(
                analyzing = false,
                ready = true,
                truncated = insight.truncated,
            )
        }
    }

    fun onAskOpened() {
        _askState.value = _askState.value.copy(open = true)
    }

    fun onAskDismissed() {
        _askState.value = _askState.value.copy(open = false)
    }

    /**
     * Arithmetic first, then entities, then quotes from the page — all exact.
     * The model is consulted only where an exact answer could not be had.
     *
     * Two cases reach it. A refusal, obviously. And an overview: "what is this
     * about" is a paraphrase of the whole document, which is precisely the one
     * thing retrieval cannot do — [DocumentQa.summarize] can only list the words
     * that occur most often, and a list of words is not what was asked for. The
     * result is labelled [Answer.Generated] either way, so a reader can still
     * tell a quotation from a paraphrase.
     */
    fun ask(question: String) {
        val trimmed = question.trim()
        val engine = qa
        val exact = if (engine == null) Answer.NotReady else engine.answer(trimmed)

        _askState.value = _askState.value.copy(
            turns = _askState.value.turns +
                Turn.Question(trimmed.ifEmpty { question }) +
                AnswerPhrasing.toReply(exact),
        )

        // Everything else was answered exactly, and a model can only make an
        // exact answer worse.
        val worthGenerating = exact is Answer.NotInDocument || exact is Answer.Overview
        if (engine == null || !worthGenerating) return

        viewModelScope.launch {
            _askState.value = _askState.value.copy(thinking = true)

            val excerpts = engine.contextFor(trimmed)
            val generated = container.llm.answer(trimmed, excerpts.map { it.snippet })

            val turns = _askState.value.turns
            _askState.value = _askState.value.copy(
                thinking = false,
                // Replace the placeholder rather than stacking a bubble beneath
                // it: the refusal, or the word list, stood only while the model
                // was being asked.
                turns = if (generated == null) {
                    turns
                } else {
                    turns.dropLast(1) +
                        AnswerPhrasing.toReply(Answer.Generated(generated, excerpts))
                },
            )
        }
    }

    fun onPageSettled(index: Int) {
        viewModelScope.launch { container.documents.recordOpened(documentId, index) }
    }

    override fun onCleared() {
        pageCache.evictAll()
        renderer?.close()
        renderer = null
    }
}
