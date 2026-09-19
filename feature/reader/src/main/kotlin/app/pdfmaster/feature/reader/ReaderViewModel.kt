package app.pdfmaster.feature.reader

import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.data.PdfOpenResult
import app.pdfmaster.core.data.UnlockOutcome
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
import java.io.File

internal data class ReaderUiState(
    val document: PdfFile? = null,
    val pageCount: Int = 0,
    val initialPage: Int = 0,
    val loading: Boolean = true,
    val failed: Boolean = false,
    val password: PasswordPrompt? = null,
    /** Opened with a password — the menu offers to save a copy without it. */
    val unlocked: Boolean = false,
    val notice: ReaderNotice? = null,
)

/** The document is protected and the reader is asking for its password. */
internal data class PasswordPrompt(
    val checking: Boolean = false,
    val wrongPassword: Boolean = false,
    val unsupported: Boolean = false,
)

/** A one-line result shown over the page, then cleared. */
internal enum class ReaderNotice { SAVED, SAVE_FAILED, SHARE_FAILED }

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

    /** The decrypted copy of a protected document, while it is open. */
    private var unlockedFile: File? = null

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
            when (val opened = container.documents.openRenderer(document)) {
                is PdfOpenResult.Opened -> show(document, opened.renderer, unlocked = false)
                PdfOpenResult.NeedsPassword ->
                    _uiState.value = ReaderUiState(document = document, loading = false, password = PasswordPrompt())
                PdfOpenResult.Failed ->
                    _uiState.value = ReaderUiState(document = document, loading = false, failed = true)
            }
        }
    }

    fun submitPassword(password: String) {
        val document = _uiState.value.document ?: return
        if (_uiState.value.password?.checking == true) return
        _uiState.value = _uiState.value.copy(password = PasswordPrompt(checking = true))
        viewModelScope.launch {
            when (val outcome = container.unlockPdf.unlock(document, password)) {
                is UnlockOutcome.Unlocked -> {
                    unlockedFile = outcome.file
                    when (val opened = container.documents.openRenderer(outcome.file)) {
                        is PdfOpenResult.Opened -> show(document, opened.renderer, unlocked = true)
                        else -> _uiState.value = ReaderUiState(document = document, loading = false, failed = true)
                    }
                }
                UnlockOutcome.WrongPassword ->
                    _uiState.value = _uiState.value.copy(password = PasswordPrompt(wrongPassword = true))
                UnlockOutcome.Unsupported ->
                    _uiState.value = _uiState.value.copy(password = PasswordPrompt(unsupported = true))
                UnlockOutcome.Failed ->
                    _uiState.value = ReaderUiState(document = document, loading = false, failed = true)
            }
        }
    }

    private suspend fun show(document: PdfFile, opened: PdfPageRenderer, unlocked: Boolean) {
        rendererLock.withLock { renderer = opened }
        val count = withContext(Dispatchers.IO) { opened.pageCount }
        if (count != document.pageCount) container.documents.recordPageCount(document.id, count)
        _uiState.value = ReaderUiState(
            document = document,
            pageCount = count,
            initialPage = document.lastReadPage.coerceIn(0, (count - 1).coerceAtLeast(0)),
            loading = false,
            failed = count == 0,
            unlocked = unlocked,
        )
    }

    /**
     * Saves the document where the user chose. With [withoutPassword], it is
     * the decrypted copy that is saved — that is what "Remove password" does.
     */
    fun saveAs(destination: Uri, withoutPassword: Boolean) {
        val document = _uiState.value.document ?: return
        viewModelScope.launch {
            val file = unlockedFile
            val saved = if (withoutPassword && file != null) {
                container.transfer.saveAs(file, destination)
            } else {
                container.transfer.saveAs(document, destination)
            }
            _uiState.value = _uiState.value.copy(notice = if (saved) ReaderNotice.SAVED else ReaderNotice.SAVE_FAILED)
        }
    }

    /** The document as it is on disk — a protected file is shared still protected. */
    suspend fun shareUri(): Uri? {
        val document = _uiState.value.document ?: return null
        return container.transfer.shareUri(document).also {
            if (it == null) _uiState.value = _uiState.value.copy(notice = ReaderNotice.SHARE_FAILED)
        }
    }

    fun onNoticeShown() {
        _uiState.value = _uiState.value.copy(notice = null)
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
        unlockedFile?.let { runCatching { it.delete() } }
        unlockedFile = null
    }
}
