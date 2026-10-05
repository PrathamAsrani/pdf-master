package app.pdfmaster.feature.images

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.data.ExportedImages
import app.pdfmaster.core.data.PdfImageOpen
import app.pdfmaster.core.data.PdfImageSource
import app.pdfmaster.core.model.ImageResolution
import app.pdfmaster.core.model.PageSelection
import app.pdfmaster.core.model.PdfImageMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class ToJpgStage { CHOOSING, OPENING, PASSWORD, READY, WORKING, DONE, FAILED }

/** Why a file could not be opened, for the screen to put into words. */
internal enum class OpenProblem { NOT_PDF, UNSUPPORTED, FAILED }

internal data class PdfToImagesUiState(
    val stage: ToJpgStage = ToJpgStage.CHOOSING,
    val sourceName: String? = null,
    val pageCount: Int = 0,
    val readableImages: Int = 0,
    val unreadableImages: Int = 0,
    val mode: PdfImageMode = PdfImageMode.PAGES,
    val allPages: Boolean = true,
    val pagesText: String = "",
    val resolution: ImageResolution = ImageResolution.NORMAL,
    val wrongPassword: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
    val result: ExportedImages? = null,
    val problem: OpenProblem? = null,
    /** A failure while writing pictures, in the use case's words. */
    val error: String? = null,
) {
    /** The pages chosen, or the reason the typed selection is not usable. */
    val selection: PageSelection.Result
        get() = if (allPages) {
            PageSelection.Result.Valid((0 until pageCount).toList())
        } else {
            PageSelection.parse(pagesText, pageCount)
        }

    /** How many pictures the action will make. */
    val outputCount: Int
        get() = when (mode) {
            PdfImageMode.PAGES -> (selection as? PageSelection.Result.Valid)?.pages?.size ?: 0
            PdfImageMode.EXTRACT -> readableImages
        }

    val canRun: Boolean get() = stage == ToJpgStage.READY && outputCount > 0

    val progress: Float get() = if (total <= 0) 0f else completed.toFloat() / total
}

/**
 * PDF to JPG. Opening, the password, and the run are all here; the screen
 * holds nothing but the password being typed, which is never put in state
 * that outlives the attempt.
 */
internal class PdfToImagesViewModel(private val container: AppContainer) : ViewModel() {

    private val useCase = container.pdfToImages
    private val _uiState = MutableStateFlow(PdfToImagesUiState())
    val uiState: StateFlow<PdfToImagesUiState> = _uiState.asStateFlow()

    private var uri: Uri? = null
    private var source: PdfImageSource? = null

    fun choose(picked: Uri) {
        useCase.close(source)
        source = null
        uri = picked
        _uiState.value = PdfToImagesUiState(stage = ToJpgStage.OPENING, resolution = _uiState.value.resolution)
        open(password = null)
    }

    fun submitPassword(password: String) {
        if (password.isEmpty()) return
        _uiState.update { it.copy(stage = ToJpgStage.OPENING, wrongPassword = false) }
        open(password)
    }

    private fun open(password: String?) {
        val target = uri ?: return
        viewModelScope.launch {
            when (val outcome = useCase.open(target, password)) {
                is PdfImageOpen.Opened -> {
                    val opened = outcome.source
                    source = opened
                    _uiState.update {
                        it.copy(
                            stage = ToJpgStage.READY,
                            sourceName = opened.name,
                            pageCount = opened.pageCount,
                            readableImages = opened.readableImages,
                            unreadableImages = opened.unreadableImages,
                            wrongPassword = false,
                        )
                    }
                }
                PdfImageOpen.NeedsPassword -> _uiState.update { it.copy(stage = ToJpgStage.PASSWORD) }
                PdfImageOpen.WrongPassword -> _uiState.update { it.copy(stage = ToJpgStage.PASSWORD, wrongPassword = true) }
                PdfImageOpen.NotPdf -> fail(OpenProblem.NOT_PDF)
                PdfImageOpen.Unsupported -> fail(OpenProblem.UNSUPPORTED)
                PdfImageOpen.Failed -> fail(OpenProblem.FAILED)
            }
        }
    }

    fun setMode(mode: PdfImageMode) = _uiState.update { it.copy(mode = mode) }
    fun setAllPages(all: Boolean) = _uiState.update { it.copy(allPages = all) }
    fun setPagesText(text: String) = _uiState.update { it.copy(pagesText = text) }
    fun setResolution(resolution: ImageResolution) = _uiState.update { it.copy(resolution = resolution) }

    fun run() {
        val state = _uiState.value
        val opened = source ?: return
        if (!state.canRun) return
        _uiState.update { it.copy(stage = ToJpgStage.WORKING, completed = 0, total = state.outputCount, error = null) }
        viewModelScope.launch {
            val progress: (Int, Int) -> Unit = { done, total -> _uiState.update { it.copy(completed = done, total = total) } }
            val result = when (state.mode) {
                PdfImageMode.PAGES -> {
                    val pages = (state.selection as PageSelection.Result.Valid).pages
                    useCase.renderPages(opened, pages, state.resolution, progress)
                }
                PdfImageMode.EXTRACT -> useCase.extractImages(opened, progress)
            }
            result.fold(
                onSuccess = { exported -> _uiState.update { it.copy(stage = ToJpgStage.DONE, result = exported) } },
                onFailure = { failure -> _uiState.update { it.copy(stage = ToJpgStage.READY, error = failure.message) } },
            )
        }
    }

    fun startOver() {
        useCase.close(source)
        source = null
        uri = null
        _uiState.value = PdfToImagesUiState(resolution = _uiState.value.resolution)
    }

    fun dismissError() = _uiState.update { it.copy(error = null) }

    private fun fail(problem: OpenProblem) =
        _uiState.update { it.copy(stage = ToJpgStage.FAILED, problem = problem) }

    override fun onCleared() {
        useCase.close(source)
    }
}
