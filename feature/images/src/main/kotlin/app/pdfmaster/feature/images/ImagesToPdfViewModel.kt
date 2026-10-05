package app.pdfmaster.feature.images

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.data.PickedImage
import app.pdfmaster.core.model.ImageMargin
import app.pdfmaster.core.model.ImageOrientation
import app.pdfmaster.core.model.ImagePageSize
import app.pdfmaster.core.model.ImagesToPdfOptions
import app.pdfmaster.core.model.PdfFile
import app.pdfmaster.core.model.moveItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class ToPdfStage { PICKING, WORKING, DONE }

internal data class ImagesToPdfUiState(
    val stage: ToPdfStage = ToPdfStage.PICKING,
    val images: List<PickedImage> = emptyList(),
    val options: ImagesToPdfOptions = ImagesToPdfOptions(),
    val name: String = "",
    val importing: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
    val saved: List<PdfFile> = emptyList(),
    /** Pages whose picture went in as its own bytes, out of [total]. */
    val keptOriginal: Int = 0,
    /** Names of files that could not be read, from the last pick. */
    val rejected: List<String> = emptyList(),
    /** Set when a pick went over [MAX_IMAGES] and some were left out. */
    val overLimit: Boolean = false,
    val error: String? = null,
) {
    val canConvert: Boolean
        get() = stage == ToPdfStage.PICKING && images.isNotEmpty() && !importing &&
            (options.oneFilePerImage || name.isNotBlank())

    val progress: Float get() = if (total <= 0) 0f else completed.toFloat() / total
}

/**
 * JPG to PDF. The list is one immutable list: moving is [moveItem], removing
 * is a filter, and nothing else can change which pictures are in it — the
 * same rule Arrange follows, so reordering can never lose a picture.
 */
internal class ImagesToPdfViewModel(private val container: AppContainer) : ViewModel() {

    private val useCase = container.imagesToPdf
    private val _uiState = MutableStateFlow(ImagesToPdfUiState(name = useCase.suggestedName()))
    val uiState: StateFlow<ImagesToPdfUiState> = _uiState.asStateFlow()

    fun add(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val room = MAX_IMAGES - _uiState.value.images.size
        val taken = uris.take(room.coerceAtLeast(0))
        _uiState.update { it.copy(importing = true, rejected = emptyList(), overLimit = uris.size > taken.size, error = null) }
        viewModelScope.launch {
            val result = useCase.import(taken)
            _uiState.update {
                it.copy(
                    images = it.images + result.accepted,
                    rejected = result.rejected,
                    importing = false,
                )
            }
        }
    }

    fun rotate(id: String) = updateImage(id) { it.copy(quarterTurns = (it.quarterTurns + 1) % 4) }

    fun move(id: String, by: Int) {
        _uiState.update { state ->
            val from = state.images.indexOfFirst { it.id == id }
            val to = from + by
            if (from < 0 || to !in state.images.indices) state
            else state.copy(images = state.images.moveItem(from, to))
        }
    }

    fun remove(id: String) {
        val image = _uiState.value.images.firstOrNull { it.id == id } ?: return
        useCase.discard(listOf(image))
        _uiState.update { state -> state.copy(images = state.images.filterNot { it.id == id }) }
    }

    fun setPageSize(size: ImagePageSize) = setOptions { it.copy(pageSize = size) }
    fun setOrientation(orientation: ImageOrientation) = setOptions { it.copy(orientation = orientation) }
    fun setMargin(margin: ImageMargin) = setOptions { it.copy(margin = margin) }
    fun setOneFilePerImage(each: Boolean) = setOptions { it.copy(oneFilePerImage = each) }
    fun setName(name: String) = _uiState.update { it.copy(name = name) }
    fun dismissNotice() = _uiState.update { it.copy(rejected = emptyList(), overLimit = false, error = null) }

    fun convert() {
        val state = _uiState.value
        if (!state.canConvert) return
        _uiState.update { it.copy(stage = ToPdfStage.WORKING, completed = 0, total = state.images.size, error = null) }
        viewModelScope.launch {
            val result = useCase.convert(state.images, state.options, state.name.trim()) { done, total ->
                _uiState.update { it.copy(completed = done, total = total) }
            }
            result.fold(
                onSuccess = { written ->
                    _uiState.update {
                        it.copy(
                            stage = ToPdfStage.DONE,
                            saved = written.documents,
                            keptOriginal = written.keptOriginal,
                            images = emptyList(),
                        )
                    }
                },
                onFailure = { failure ->
                    _uiState.update { it.copy(stage = ToPdfStage.PICKING, error = failure.message) }
                },
            )
        }
    }

    fun startOver() {
        _uiState.value = ImagesToPdfUiState(name = useCase.suggestedName(), options = _uiState.value.options)
    }

    override fun onCleared() {
        // Copies of pictures never converted are the app's to clean up.
        useCase.discard(_uiState.value.images)
    }

    private fun setOptions(change: (ImagesToPdfOptions) -> ImagesToPdfOptions) =
        _uiState.update { it.copy(options = change(it.options)) }

    private fun updateImage(id: String, change: (PickedImage) -> PickedImage) =
        _uiState.update { state -> state.copy(images = state.images.map { if (it.id == id) change(it) else it }) }

    companion object {
        /** A generous batch that still fits comfortably in memory one page at a time. */
        const val MAX_IMAGES = 200
    }
}
