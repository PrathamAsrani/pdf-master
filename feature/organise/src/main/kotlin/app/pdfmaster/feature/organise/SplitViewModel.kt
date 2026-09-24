package app.pdfmaster.feature.organise

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.data.PdfOpenResult
import app.pdfmaster.core.data.SplitPlan
import app.pdfmaster.core.pdf.SplitPlans
import app.pdfmaster.core.model.PdfFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The four ways this app will cut a document up. */
internal enum class SplitMode { RANGES, EVERY_PAGE, CHOSEN, INTO_FILES }

/** One range the user is editing. Page numbers, one-based, as typed. */
internal data class RangeEntry(val from: String = "", val to: String = "")

internal data class SplitUiState(
    val document: PdfFile? = null,
    val pageCount: Int = 0,
    val mode: SplitMode = SplitMode.RANGES,
    val ranges: List<RangeEntry> = listOf(RangeEntry()),
    val chosen: Set<Int> = emptySet(),
    /** Multi-split: how many files, as typed, before it is known to be valid. */
    val fileCountText: String = "",
    /** Multi-split: which file each page belongs to, by zero-based page. */
    val fileOfPage: List<Int> = emptyList(),
    /** Multi-split: the file that tapping a page puts it in. */
    val paintingFile: Int = 0,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val message: String? = null,
    /** The documents the split produced, once it has run. */
    val saved: List<PdfFile> = emptyList(),
) {
    /** How many files the current settings would produce. */
    val partCount: Int
        get() = when (mode) {
            SplitMode.RANGES -> ranges.count { it.resolve(pageCount) != null }
            SplitMode.EVERY_PAGE -> pageCount
            SplitMode.CHOSEN -> if (chosen.isEmpty()) 0 else 1
            SplitMode.INTO_FILES -> if (fileCountValid) fileCount else 0
        }

    /** Multi-split: the number asked for, or zero while nothing usable is typed. */
    val fileCount: Int get() = fileCountText.toIntOrNull() ?: 0

    val fileCountValid: Boolean get() = SplitPlans.fileCountFits(pageCount, fileCount)

    /**
     * Why the typed number cannot be used, or null when it can. Shown as it is
     * typed rather than on the button, so nobody fills in the whole screen and
     * is refused at the end.
     */
    val fileCountProblem: FileCountProblem?
        get() = when {
            fileCountText.isBlank() -> null
            fileCount < 1 -> FileCountProblem.TOO_FEW
            fileCount > pageCount -> FileCountProblem.TOO_MANY
            else -> null
        }

    /** True once every file has at least one page in it. */
    val everyFileUsed: Boolean
        get() = fileCountValid && SplitPlans.everyFileUsed(pageCount, fileCount) {
            fileOfPage.getOrElse(it) { 0 }
        }

    val canRun: Boolean
        get() = !busy && pageCount > 1 && partCount > 0 &&
            (mode != SplitMode.INTO_FILES || (fileCountValid && everyFileUsed))
}

/** What is wrong with the number of files someone asked for. */
internal enum class FileCountProblem { TOO_FEW, TOO_MANY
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

    /**
     * Multi-split: how many files to make.
     *
     * Changing the count re-deals every page evenly, because an assignment made
     * for four files means nothing once there are six, and leaving the old one
     * in place would silently produce empty files.
     */
    fun setFileCount(text: String) {
        val state = _uiState.value
        val digits = text.filter(Char::isDigit).take(4)
        val wanted = digits.toIntOrNull() ?: 0
        _uiState.value = state.copy(
            fileCountText = digits,
            fileOfPage = if (SplitPlans.fileCountFits(state.pageCount, wanted)) {
                SplitPlans.evenGroups(state.pageCount, wanted)
            } else {
                emptyList()
            },
            paintingFile = 0,
        )
    }

    /** Which file the next tapped page joins. */
    fun paintWith(file: Int) {
        val state = _uiState.value
        if (file in 0 until state.fileCount) _uiState.value = state.copy(paintingFile = file)
    }

    /** Puts one page in the file currently being filled. */
    fun assignPage(pageIndex: Int) {
        val state = _uiState.value
        if (pageIndex !in state.fileOfPage.indices) return
        _uiState.value = state.copy(
            fileOfPage = state.fileOfPage.toMutableList().also { it[pageIndex] = state.paintingFile },
        )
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
            SplitMode.INTO_FILES -> SplitPlan.IntoFiles(state.fileCount, state.fileOfPage)
        }

        viewModelScope.launch {
            _uiState.value = state.copy(busy = true, message = null)
            container.organisePdf.split(document, plan)
                .onSuccess { parts ->
                    _uiState.value = _uiState.value.copy(busy = false, saved = parts)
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

    fun rename(document: PdfFile, name: String) {
        viewModelScope.launch {
            container.documents.rename(document.id, name)
            val updated = container.documents.byId(document.id) ?: return@launch
            _uiState.value = _uiState.value.copy(
                saved = _uiState.value.saved.map { if (it.id == updated.id) updated else it },
            )
        }
    }

    /** Closes the results sheet and leaves the screen. */
    fun clearSaved() {
        _uiState.value = _uiState.value.copy(saved = emptyList())
    }
}
