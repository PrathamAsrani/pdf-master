package app.pdfmaster.feature.scan

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.model.CropQuad
import app.pdfmaster.core.model.ExportOptions
import app.pdfmaster.core.model.PageSize
import app.pdfmaster.core.model.PdfFile
import app.pdfmaster.core.model.Quality
import app.pdfmaster.core.model.ScanPage
import app.pdfmaster.core.model.moveItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal data class ScanUiState(
    val pages: List<ScanPage> = emptyList(),
    val fileName: String = "",
    val pageSize: PageSize = PageSize.A4,
    val quality: Quality = Quality.BALANCED,
    val building: Boolean = false,
    val builtPages: Int = 0,
    val result: PdfFile? = null,
    val error: String? = null,
) {
    val exportOptions: ExportOptions
        get() = ExportOptions(fileName = fileName, pageSize = pageSize, quality = quality)
}

/**
 * The whole images-to-PDF state machine, scoped to the scan navigation graph so
 * every screen in the flow — add, camera, arrange, crop, export — reads and
 * writes one list of pages.
 *
 * The page list is the source of truth for ordering: a page's number is its
 * index, computed when the grid draws. Nothing stores a number, so nothing can
 * carry a stale one into the export.
 */
internal class ScanViewModel(private val container: AppContainer) : ViewModel() {

    private val _uiState = MutableStateFlow(ScanUiState())
    val uiState: StateFlow<ScanUiState> = _uiState.asStateFlow()

    private var nextId = 1L

    init {
        viewModelScope.launch {
            val settings = container.settings.settings.first()
            _uiState.update {
                it.copy(
                    fileName = container.storage.suggestedDocumentName(),
                    pageSize = settings.defaultPageSize,
                    quality = settings.defaultQuality,
                )
            }
        }
    }

    /** Copies the picked images into app storage, keeping the order the user picked them in. */
    fun addPickedImages(uris: List<Uri>) = viewModelScope.launch {
        if (uris.isEmpty()) return@launch
        val imported = withContext(Dispatchers.IO) {
            uris.mapNotNull { container.storage.importImage(it) }
        }
        appendFiles(imported)
    }

    /** A camera capture is already a file we own. */
    fun addCapture(file: File) {
        appendFiles(listOf(file))
    }

    private fun appendFiles(files: List<File>) {
        if (files.isEmpty()) return
        val added = files.map { file -> ScanPage(id = nextId++, imagePath = file.absolutePath) }
        _uiState.update { state -> state.copy(pages = state.pages + added) }
        // Each new page gets its corners found in the background. Only a page
        // still untouched is updated, so a crop the user set while this ran is
        // never overwritten; a photo with no page found keeps the whole frame.
        added.forEach { page ->
            viewModelScope.launch {
                val quad = withContext(Dispatchers.Default) { runCatching { edgeFinder.find(page) }.getOrNull() } ?: return@launch
                _uiState.update { state ->
                    state.copy(pages = state.pages.map { if (it.id == page.id && it.quad.isFull) it.copy(quad = quad) else it })
                }
                evict(page.id)
            }
        }
    }

    /** The page's edges found again — the crop editor's Auto button. Null when no page is found. */
    suspend fun detectEdges(page: ScanPage): CropQuad? =
        withContext(Dispatchers.Default) { runCatching { edgeFinder.find(page) }.getOrNull() }

    private val edgeFinder = app.pdfmaster.core.pdf.PageEdgeFinder()

    fun remove(pageId: Long) {
        _uiState.update { state ->
            val page = state.pages.firstOrNull { it.id == pageId }
            if (page != null) {
                container.thumbnails.evict(page)
                container.storage.deletePageFiles(listOf(page.imagePath))
            }
            state.copy(pages = state.pages.filterNot { it.id == pageId })
        }
    }

    /** Reorder. [moveItem] guarantees the page count cannot change. */
    fun movePage(from: Int, to: Int) {
        _uiState.update { it.copy(pages = it.pages.moveItem(from, to)) }
    }

    fun updateQuad(pageId: Long, quad: CropQuad) {
        _uiState.update { state ->
            state.copy(
                pages = state.pages.map { page ->
                    if (page.id == pageId) page.copy(quad = quad) else page
                },
            )
        }
        evict(pageId)
    }

    fun rotatePage(pageId: Long) {
        _uiState.update { state ->
            state.copy(
                pages = state.pages.map { page -> if (page.id == pageId) page.rotatedCw() else page },
            )
        }
        evict(pageId)
    }

    fun page(pageId: Long): ScanPage? = _uiState.value.pages.firstOrNull { it.id == pageId }

    fun setFileName(name: String) = _uiState.update { it.copy(fileName = name) }
    fun setPageSize(size: PageSize) = _uiState.update { it.copy(pageSize = size) }
    fun setQuality(quality: Quality) = _uiState.update { it.copy(quality = quality) }
    fun clearError() = _uiState.update { it.copy(error = null) }

    /** 18 Building — real progress, one tick per page written. */
    fun export() = viewModelScope.launch {
        val state = _uiState.value
        if (state.pages.isEmpty() || state.building) return@launch
        _uiState.update { it.copy(building = true, builtPages = 0, error = null) }

        val outcome = container.exportPdf(
            pages = state.pages,
            options = state.exportOptions,
        ) { done, _ ->
            _uiState.update { it.copy(builtPages = done) }
        }

        outcome
            .onSuccess { document ->
                container.thumbnails.clear()
                _uiState.update { it.copy(building = false, result = document, pages = emptyList()) }
            }
            .onFailure { failure ->
                _uiState.update {
                    it.copy(building = false, error = failure.message ?: "Unknown error")
                }
            }
    }

    private fun evict(pageId: Long) {
        _uiState.value.pages.firstOrNull { it.id == pageId }?.let { container.thumbnails.evict(it) }
    }

    /** Dropping the flow discards the working images; nothing half-finished is kept. */
    fun discard() {
        container.storage.deletePageFiles(_uiState.value.pages.map { it.imagePath })
        container.thumbnails.clear()
        _uiState.update { it.copy(pages = emptyList()) }
    }
}
