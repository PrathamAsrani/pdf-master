package app.pdfmaster.feature.organise

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.data.MergePage
import app.pdfmaster.core.data.MergeSource
import app.pdfmaster.core.model.AppSettings
import app.pdfmaster.core.model.ExportOptions
import app.pdfmaster.core.model.PdfFile
import app.pdfmaster.core.pdf.PdfOrganiser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Which half of the merge is on screen. */
internal enum class MergeStep { DOCUMENTS, PAGES }

internal data class MergeUiState(
    val step: MergeStep = MergeStep.DOCUMENTS,
    val sources: List<MergeSource> = emptyList(),
    /** Every page that will be in the result, in the order it will appear. */
    val pages: List<MergePage> = emptyList(),
    val selectedPageId: String? = null,
    val busy: Boolean = false,
    val message: String? = null,
    /** What was written, once it has been. Empty until then. */
    val saved: List<PdfFile> = emptyList(),
) {
    val canContinue: Boolean get() = sources.isNotEmpty()
    val canSave: Boolean get() = pages.isNotEmpty() && !busy
    val isFull: Boolean get() = sources.size >= PdfOrganiser.MAX_DOCUMENTS
}

/**
 * Putting several documents into one.
 *
 * The whole model is one flat list of pages. Reordering documents, reordering
 * pages within a document and dropping a page are then the same operation on
 * that list, which is why none of them has its own code — and why a page can
 * never be lost to a reorder, exactly as in the scanner's Arrange step.
 */
internal class MergeViewModel(
    private val container: AppContainer,
    private val settings: AppSettings,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MergeUiState())
    val uiState: StateFlow<MergeUiState> = _uiState.asStateFlow()

    /** Page one of a source document, for the page grid. */
    suspend fun preview(page: MergePage, widthPx: Int): Bitmap? {
        val source = _uiState.value.sources.getOrNull(page.source) ?: return null
        return container.organisePdf.pagePreview(source, page.pageIndex, widthPx)
    }

    fun addDocuments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(busy = true)
            val room = PdfOrganiser.MAX_DOCUMENTS - _uiState.value.sources.size
            val added = container.organisePdf.inspect(uris.take(room.coerceAtLeast(0)))
            _uiState.value = _uiState.value.copy(
                busy = false,
                message = when {
                    added.isEmpty() -> "None of those could be read as a PDF."
                    uris.size > room -> "Only $room more documents fit in one merge."
                    else -> null
                },
            )
            appendSources(added)
        }
    }

    fun addImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(busy = true)
            val options = ExportOptions(
                fileName = "pictures",
                pageSize = settings.defaultPageSize,
                quality = settings.defaultQuality,
            )
            val source = container.organisePdf.pdfFromImages(uris, options)
            _uiState.value = _uiState.value.copy(
                busy = false,
                message = if (source == null) "Those pictures could not be added." else null,
            )
            source?.let { appendSources(listOf(it)) }
        }
    }

    /** New documents go on the end, with all their pages, in order. */
    private fun appendSources(added: List<MergeSource>) {
        if (added.isEmpty()) return
        val state = _uiState.value
        val first = state.sources.size
        val pages = added.flatMapIndexed { offset, source ->
            (0 until source.pageCount).map { MergePage(source = first + offset, pageIndex = it) }
        }
        _uiState.value = state.copy(sources = state.sources + added, pages = state.pages + pages)
    }

    /**
     * Moves a whole document and every page it contributed.
     *
     * Its pages may already have been shuffled among another document's, so
     * what moves is the block of pages belonging to it, kept in their current
     * relative order and reinserted where that document now sits.
     */
    fun moveDocument(from: Int, to: Int) {
        val state = _uiState.value
        if (from !in state.sources.indices || to !in state.sources.indices || from == to) return

        val order = state.sources.indices.toMutableList()
        order.add(to, order.removeAt(from))

        val pages = order.flatMap { source -> state.pages.filter { it.source == source } }
        _uiState.value = state.copy(pages = pages)
        reindex(order)
    }

    /** Rewrites source indices so they match the new document order. */
    private fun reindex(order: List<Int>) {
        val state = _uiState.value
        val moved = HashMap<Int, Int>()
        order.forEachIndexed { position, original -> moved[original] = position }
        _uiState.value = state.copy(
            sources = order.map { state.sources[it] },
            pages = state.pages.map { page -> page.copy(source = moved[page.source] ?: page.source) },
        )
    }

    fun removeDocument(index: Int) {
        val state = _uiState.value
        if (index !in state.sources.indices) return
        val kept = state.sources.indices.filter { it != index }
        val pages = state.pages.filterNot { it.source == index }
        val moved = HashMap<Int, Int>()
        kept.forEachIndexed { position, original -> moved[original] = position }
        _uiState.value = state.copy(
            sources = kept.map { state.sources[it] },
            pages = pages.map { it.copy(source = moved[it.source] ?: it.source) },
        )
    }

    fun goToPages() {
        _uiState.value = _uiState.value.copy(step = MergeStep.PAGES, selectedPageId = null)
    }

    fun goToDocuments() {
        _uiState.value = _uiState.value.copy(step = MergeStep.DOCUMENTS, selectedPageId = null)
    }

    fun selectPage(id: String?) {
        val current = _uiState.value.selectedPageId
        _uiState.value = _uiState.value.copy(selectedPageId = if (current == id) null else id)
    }

    /** Moves the selected page one place. Nothing here can lose a page. */
    fun movePage(by: Int) {
        val state = _uiState.value
        val id = state.selectedPageId ?: return
        val from = state.pages.indexOfFirst { it.id == id }
        if (from < 0) return
        val to = (from + by).coerceIn(0, state.pages.size - 1)
        if (to == from) return

        val pages = state.pages.toMutableList()
        pages.add(to, pages.removeAt(from))
        _uiState.value = state.copy(pages = pages)
    }

    fun removeSelectedPage() {
        val state = _uiState.value
        val id = state.selectedPageId ?: return
        _uiState.value = state.copy(
            pages = state.pages.filterNot { it.id == id },
            selectedPageId = null,
        )
    }

    fun save(name: String) {
        val state = _uiState.value
        if (!state.canSave) return
        viewModelScope.launch {
            _uiState.value = state.copy(busy = true, message = null)
            container.organisePdf.merge(state.sources, state.pages, name)
                .onSuccess { _uiState.value = _uiState.value.copy(busy = false, saved = listOf(it)) }
                .onFailure {
                    _uiState.value = _uiState.value.copy(
                        busy = false,
                        message = it.message ?: "That merge could not be saved.",
                    )
                }
        }
    }

    fun dismissMessage() {
        _uiState.value = _uiState.value.copy(message = null)
    }

    /** Renames something already written, and keeps the sheet in step with it. */
    fun rename(document: PdfFile, name: String) {
        viewModelScope.launch {
            container.documents.rename(document.id, name)
            val updated = container.documents.byId(document.id) ?: return@launch
            _uiState.value = _uiState.value.copy(
                saved = _uiState.value.saved.map { if (it.id == updated.id) updated else it },
            )
        }
    }
}
