package app.pdfmaster.feature.reader

import android.graphics.Bitmap
import android.util.LruCache
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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

    fun onPageSettled(index: Int) {
        viewModelScope.launch { container.documents.recordOpened(documentId, index) }
    }

    override fun onCleared() {
        pageCache.evictAll()
        renderer?.close()
        renderer = null
    }
}
