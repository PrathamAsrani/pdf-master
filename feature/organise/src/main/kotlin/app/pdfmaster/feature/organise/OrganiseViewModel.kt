package app.pdfmaster.feature.organise

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.data.MergePage
import app.pdfmaster.core.data.MergeSource
import app.pdfmaster.core.data.OrganiseOpen
import app.pdfmaster.core.model.AppSettings
import app.pdfmaster.core.model.ExportOptions
import app.pdfmaster.core.model.PdfFile
import app.pdfmaster.core.pdf.PdfOrganiser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Why the document could not be organised at all. */
internal enum class OrganiseProblem { GONE, LOCKED, UNREADABLE }

/** Something worth a toast, said once. */
internal enum class OrganiseMessage { NOT_READ, PICTURES_FAILED, LAST_PAGE, SAVE_FAILED }

internal data class OrganiseUiState(
    val document: PdfFile? = null,
    val sources: List<MergeSource> = emptyList(),
    /** Every page of the result, in the order it will be written. */
    val pages: List<MergePage> = emptyList(),
    /** The document as it was opened: for Reset, and for knowing nothing changed. */
    val original: List<MergePage> = emptyList(),
    val selected: Set<String> = emptySet(),
    /** Earlier page lists, newest last. */
    val history: List<List<MergePage>> = emptyList(),
    val loading: Boolean = true,
    val busy: Boolean = false,
    val problem: OrganiseProblem? = null,
    val message: OrganiseMessage? = null,
    val saved: List<PdfFile> = emptyList(),
) {
    val changed: Boolean get() = OrganiseEdits.changed(pages, original)
    val canSave: Boolean get() = !loading && !busy && pages.isNotEmpty() && changed
    val canUndo: Boolean get() = history.isNotEmpty() && !busy
    val allSelected: Boolean get() = pages.isNotEmpty() && selected.size == pages.size
}

/**
 * 30 Organize PDF: sort, turn, delete, duplicate and add pages to one
 * document, then save it as a new one.
 *
 * Built on Merge's model and writer — the opened document is source 0, every
 * file added later is another source, and a blank page is a page from
 * nowhere. Nothing is redrawn and the original is never touched.
 */
internal class OrganiseViewModel(
    private val container: AppContainer,
    private val settings: AppSettings,
    private val documentId: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow(OrganiseUiState())
    val uiState: StateFlow<OrganiseUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val document = container.documents.byId(documentId)
            if (document == null) {
                _uiState.value = OrganiseUiState(loading = false, problem = OrganiseProblem.GONE)
                return@launch
            }
            _uiState.value = when (val opened = container.organisePdf.openForOrganising(document)) {
                is OrganiseOpen.Opened -> {
                    val pages = (0 until opened.source.pageCount).map { MergePage(source = 0, pageIndex = it) }
                    OrganiseUiState(
                        document = document,
                        sources = listOf(opened.source),
                        pages = pages,
                        original = pages,
                        loading = false,
                    )
                }
                OrganiseOpen.Locked -> OrganiseUiState(document = document, loading = false, problem = OrganiseProblem.LOCKED)
                OrganiseOpen.Failed -> OrganiseUiState(document = document, loading = false, problem = OrganiseProblem.UNREADABLE)
            }
        }
    }

    suspend fun preview(page: MergePage, widthPx: Int): Bitmap? {
        if (page.isBlank) return null
        val source = _uiState.value.sources.getOrNull(page.source) ?: return null
        return container.organisePdf.pagePreview(source, page.pageIndex, widthPx)
    }

    /** Applies one edit, remembering the list before it so Undo can bring it back. */
    private fun edit(selected: Set<String>? = null, change: (List<MergePage>) -> List<MergePage>) {
        val state = _uiState.value
        val next = change(state.pages)
        if (next == state.pages) return
        _uiState.value = state.copy(
            pages = next,
            history = (state.history + listOf(state.pages)).takeLast(MAX_UNDO),
            selected = (selected ?: state.selected).filterTo(HashSet()) { id -> next.any { it.id == id } },
        )
    }

    fun toggle(id: String) {
        val state = _uiState.value
        _uiState.value = state.copy(selected = if (id in state.selected) state.selected - id else state.selected + id)
    }

    fun selectAll() {
        val state = _uiState.value
        _uiState.value = state.copy(selected = if (state.allSelected) emptySet() else state.pages.map { it.id }.toSet())
    }

    fun clearSelection() {
        _uiState.value = _uiState.value.copy(selected = emptySet())
    }

    fun move(from: Int, to: Int) = edit { OrganiseEdits.move(it, from, to) }

    fun rotate(quarterTurns: Int) {
        val selected = _uiState.value.selected
        edit { OrganiseEdits.rotate(it, selected, quarterTurns) }
    }

    fun delete() {
        val state = _uiState.value
        if (OrganiseEdits.delete(state.pages, state.selected) == null) {
            _uiState.value = state.copy(message = OrganiseMessage.LAST_PAGE)
            return
        }
        edit(selected = emptySet()) { OrganiseEdits.delete(it, state.selected) ?: it }
    }

    fun duplicate() {
        val selected = _uiState.value.selected
        edit { OrganiseEdits.duplicate(it, selected) }
    }

    fun insertBlank() {
        val state = _uiState.value
        val at = OrganiseEdits.insertionIndex(state.pages, state.selected)
        edit(selected = emptySet()) { OrganiseEdits.insertBlank(it, state.sources, at) }
    }

    fun reverse() = edit { OrganiseEdits.reverse(it) }

    fun duplex() = edit { OrganiseEdits.duplex(it) }

    fun reset() = edit(selected = emptySet()) { _uiState.value.original }

    fun undo() {
        val state = _uiState.value
        val previous = state.history.lastOrNull() ?: return
        _uiState.value = state.copy(
            pages = previous,
            history = state.history.dropLast(1),
            selected = state.selected.filterTo(HashSet()) { id -> previous.any { it.id == id } },
        )
    }

    fun addDocuments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(busy = true)
            val room = PdfOrganiser.MAX_DOCUMENTS - _uiState.value.sources.size
            val added = container.organisePdf.inspect(uris.take(room.coerceAtLeast(0)))
            _uiState.value = _uiState.value.copy(
                busy = false,
                message = if (added.size < uris.size) OrganiseMessage.NOT_READ else null,
            )
            insertSources(added)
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
                message = if (source == null) OrganiseMessage.PICTURES_FAILED else null,
            )
            source?.let { insertSources(listOf(it)) }
        }
    }

    /** New sources join the list; their pages go in at the insertion point, in order. */
    private fun insertSources(added: List<MergeSource>) {
        if (added.isEmpty()) return
        val state = _uiState.value
        var at = OrganiseEdits.insertionIndex(state.pages, state.selected)
        val first = state.sources.size
        _uiState.value = state.copy(sources = state.sources + added)
        edit(selected = emptySet()) { pages ->
            added.foldIndexed(pages) { offset, acc, source ->
                OrganiseEdits.insertSource(acc, first + offset, source, at).also { at += source.pageCount }
            }
        }
    }

    fun save(name: String) {
        val state = _uiState.value
        if (!state.canSave) return
        viewModelScope.launch {
            _uiState.value = state.copy(busy = true, message = null)
            container.organisePdf.merge(state.sources, state.pages, name)
                .onSuccess { _uiState.value = _uiState.value.copy(busy = false, saved = listOf(it)) }
                .onFailure { _uiState.value = _uiState.value.copy(busy = false, message = OrganiseMessage.SAVE_FAILED) }
        }
    }

    fun dismissMessage() {
        _uiState.value = _uiState.value.copy(message = null)
    }

    fun clearSaved() {
        _uiState.value = _uiState.value.copy(saved = emptyList())
    }

    fun rename(document: PdfFile, name: String) {
        viewModelScope.launch {
            container.documents.rename(document.id, name)
            val updated = container.documents.byId(document.id) ?: return@launch
            _uiState.value = _uiState.value.copy(
                saved = _uiState.value.saved.map { if (it.id == updated.id) updated else it },
            )
        }
    }

    private companion object {
        const val MAX_UNDO = 50
    }
}
