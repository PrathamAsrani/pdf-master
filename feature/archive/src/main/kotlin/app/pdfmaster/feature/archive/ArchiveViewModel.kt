package app.pdfmaster.feature.archive

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.data.ZipCancelled
import app.pdfmaster.core.data.ZipCompression
import app.pdfmaster.core.data.ZipResult
import app.pdfmaster.core.data.ZipSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class ZipStage { PICKING, WORKING, DONE }

internal data class ArchiveUiState(
    val stage: ZipStage = ZipStage.PICKING,
    val sources: List<ZipSource> = emptyList(),
    val compression: ZipCompression = ZipCompression.NORMAL,
    val name: String = "",
    val readingFolder: Boolean = false,
    val done: Long = 0,
    val total: Long = 0,
    val result: ZipResult? = null,
    val savedTo: Uri? = null,
    /** A message for the last thing that went wrong, or a cancel. */
    val message: String? = null,
    val cancelled: Boolean = false,
) {
    val fileCount: Int get() = sources.sumOf { it.fileCount }
    val totalBytes: Long get() = sources.sumOf { it.totalBytes }
    val canCreate: Boolean get() = stage == ZipStage.PICKING && sources.isNotEmpty() && name.isNotBlank() && !readingFolder
    val progress: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)

    /** The name the save dialog proposes: exactly one ".zip". */
    val fileName: String get() = name.trim().removeSuffix(".zip").removeSuffix(".ZIP").ifBlank { "Archive" } + ".zip"
}

internal class ArchiveViewModel(private val container: AppContainer) : ViewModel() {

    private val _uiState = MutableStateFlow(ArchiveUiState(name = defaultName()))
    val uiState: StateFlow<ArchiveUiState> = _uiState.asStateFlow()
    private var job: Job? = null

    fun addFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val added = container.zipArchive.describeFiles(uris)
            _uiState.update { it.copy(sources = it.sources + added, message = null) }
        }
    }

    fun addFolder(tree: Uri?) {
        tree ?: return
        _uiState.update { it.copy(readingFolder = true, message = null) }
        viewModelScope.launch {
            val folder = container.zipArchive.describeFolder(tree)
            _uiState.update {
                if (folder == null) it.copy(readingFolder = false, message = FOLDER_UNREADABLE)
                else it.copy(readingFolder = false, sources = it.sources + folder)
            }
        }
    }

    fun remove(index: Int) = _uiState.update { s -> s.copy(sources = s.sources.filterIndexed { i, _ -> i != index }) }
    fun setCompression(c: ZipCompression) = _uiState.update { it.copy(compression = c) }
    fun setName(name: String) = _uiState.update { it.copy(name = name) }

    /** Called with the place the save dialog returned. */
    fun create(destination: Uri?) {
        val state = _uiState.value
        if (destination == null || !state.canCreate) return
        _uiState.update { it.copy(stage = ZipStage.WORKING, done = 0, total = state.totalBytes, message = null, cancelled = false) }
        job = viewModelScope.launch {
            val result = container.zipArchive.create(state.sources, destination, state.compression) { done, total ->
                _uiState.update { it.copy(done = done, total = total) }
            }
            result.fold(
                onSuccess = { r -> _uiState.update { it.copy(stage = ZipStage.DONE, result = r, savedTo = destination) } },
                onFailure = { e ->
                    val cancelled = e is ZipCancelled || e is kotlinx.coroutines.CancellationException
                    _uiState.update { it.copy(stage = ZipStage.PICKING, cancelled = cancelled, message = if (cancelled) null else e.message) }
                },
            )
        }
    }

    fun cancel() {
        job?.cancel()
        _uiState.update { it.copy(stage = ZipStage.PICKING, cancelled = true) }
    }

    fun startOver() {
        _uiState.value = ArchiveUiState(name = defaultName(), compression = _uiState.value.compression)
    }

    private fun defaultName() = "Archive-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private companion object {
        const val FOLDER_UNREADABLE = "folder"
    }
}
