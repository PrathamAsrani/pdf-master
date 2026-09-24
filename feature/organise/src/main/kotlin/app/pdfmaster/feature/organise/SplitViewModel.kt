package app.pdfmaster.feature.organise

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.data.PdfOpenResult
import app.pdfmaster.core.data.SplitPlan
import app.pdfmaster.core.model.PdfFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The three ways this app will cut a document up. */
internal enum class SplitMode { RANGES, EVERY_PAGE, CHOSEN }

/** One range the user is editing. Page numbers, one-based, as typed. */
internal data class RangeEntry(val from: String = "", val to: String = "")

internal data class SplitUiState(
    val document: PdfFile? = null,
    val pageCount: Int = 0,
    val mode: SplitMode = SplitMode.RANGES,
    val ranges: List<RangeEntry> = listOf(RangeEntry()),
    val chosen: Set<Int> = emptySet(),
    val loading: Boolean = true,
    val busy: Boolean = false,
    val message: String? = null,
    val savedCount: Int = 0,
) {
    /** How many files the current settings would produce. */
    val partCount: Int
        get() = when (mode) {
            SplitMode.RANGES -> ranges.count { it.resolve(pageCount) != null }
            SplitMode.EVERY_PAGE -> pageCount
            SplitMode.CHOSEN -> if (chosen.isEmpty()) 0 else 1
        }

    val canRun: Boolean get() = !busy && pageCount > 1 && partCount > 0
}

/** A typed range, or null while it is incomplete or backwards. */
internal fun RangeEntry.resolve(pageCount: Int): IntRange? {
    val start = from.toIntOrNull() ?: return null
    val end = to.toIntOrNull() ?: return null
    if (start < 1 || end < start || start > pageCount) return null
    return start..end.coerceAtMost(pageCount)
}

/**
 * Cutting one document into several.
 *
 * The three modes are three ways of writing down a list of page groups, and
 * they all end at the same `split` call, so none of them can behave differently
 * from the others in a way nobody notices.
 */
internal class SplitViewModel(
    private val container: AppContainer,
    private val documentId: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SplitUiState())
    val uiState: StateFlow<SplitUiState> = _uiState.asStateFlow()

    private var renderer: app.pdfmaster.core.pdf.PdfPageRenderer? = null
    private val rendererLock = Mutex()

    init {
        viewModelScope.launch {
            val document = container.documents.byId(documentId)
            if (document == null) {
                _uiState.value = SplitUiState(loading = false, message = "That document is gone.")
                return@launch
            }
            when (val opened = container.documents.openRenderer(document)) {
                is PdfOpenResult.Opened -> {
                    rendererLock.withLock { renderer = opened.renderer }
                    val count = withContext(Dispatchers.IO) { opened.renderer.pageCount }
                    _uiState.value = _uiState.value.copy(
                        document = document,
                        pageCount = count,
                        loading = false,
                        // A sensible first range: the whole first half.
                        ranges = listOf(RangeEntry(from = "1", to = "${(count / 2).coerceAtLeast(1)}")),
                    )
                }
                else -> _uiState.value = SplitUiState(
                    document = document,
                    loading = false,
                    message = "That document could not be opened.",
                )
            }
        }
    }

    suspend fun page(index: Int, widthPx: Int): Bitmap? {
        val active = rendererLock.withLock { renderer } ?: return null
        return withContext(Dispatchers.IO) { active.renderPage(index, widthPx) }
    }

    override fun onCleared() {
        renderer?.close()
        renderer = null
    }

    fun setMode(mode: SplitMode) {
        _uiState.value = _uiState.value.copy(mode = mode)
    }

    fun setRange(index: Int, entry: RangeEntry) {
        val ranges = _uiState.value.ranges.toMutableList()
        if (index !in ranges.indices) return
        ranges[index] = entry
        _uiState.value = _uiState.value.copy(ranges = ranges)
    }

    /** The next range starts where the last one ended, which is nearly always right. */
    fun addRange() {
        val state = _uiState.value
        val lastEnd = state.ranges.lastOrNull()?.to?.toIntOrNull() ?: 0
        val next = (lastEnd + 1).coerceAtMost(state.pageCount)
        _uiState.value = state.copy(
            ranges = state.ranges + RangeEntry(from = "$next", to = "${state.pageCount}"),
        )
    }

    fun removeRange(index: Int) {
        val ranges = _uiState.value.ranges.filterIndexed { at, _ -> at != index }
        _uiState.value = _uiState.value.copy(ranges = ranges.ifEmpty { listOf(RangeEntry()) })
    }

    fun togglePage(pageNumber: Int) {
        val chosen = _uiState.value.chosen.toMutableSet()
        if (!chosen.add(pageNumber)) chosen.remove(pageNumber)
        _uiState.value = _uiState.value.copy(chosen = chosen)
    }

    fun run() {
        val state = _uiState.value
        val document = state.document ?: return
        if (!state.canRun) return

        val plan = when (state.mode) {
            SplitMode.RANGES -> SplitPlan.Ranges(state.ranges.mapNotNull { it.resolve(state.pageCount) })
            SplitMode.EVERY_PAGE -> SplitPlan.EveryPage
            SplitMode.CHOSEN -> SplitPlan.Chosen(state.chosen)
        }

        viewModelScope.launch {
            _uiState.value = state.copy(busy = true, message = null)
            container.organisePdf.split(document, plan)
                .onSuccess { parts ->
                    _uiState.value = _uiState.value.copy(busy = false, savedCount = parts.size)
                }
                .onFailure {
                    _uiState.value = _uiState.value.copy(
                        busy = false,
                        message = it.message ?: "That split could not be saved.",
                    )
                }
        }
    }

    fun dismissMessage() {
        _uiState.value = _uiState.value.copy(message = null)
    }
}
