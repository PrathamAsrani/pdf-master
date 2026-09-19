package app.pdfmaster.feature.convert

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.data.ConversionResult
import app.pdfmaster.core.model.DocumentFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where the one screen is in the pick → convert → done sequence. */
internal enum class ConvertStage { CHOOSING, READY, WORKING, DONE, FAILED }

internal data class ConvertUiState(
    val stage: ConvertStage = ConvertStage.CHOOSING,
    val sourceName: String? = null,
    val sourceFormat: DocumentFormat? = null,
    val completed: Int = 0,
    val total: Int = 0,
    val result: ConversionResult? = null,
    val error: String? = null,
) {
    /** What the chosen file will become, which is the whole choice the user makes. */
    val targetFormat: DocumentFormat?
        get() = when (sourceFormat) {
            DocumentFormat.PDF -> DocumentFormat.DOCX
            DocumentFormat.DOC, DocumentFormat.DOCX -> DocumentFormat.PDF
            null -> null
        }

    val progress: Float get() = if (total <= 0) 0f else completed.toFloat() / total
}

internal class ConvertViewModel(private val container: AppContainer) : ViewModel() {

    private val _uiState = MutableStateFlow(ConvertUiState())
    val uiState: StateFlow<ConvertUiState> = _uiState.asStateFlow()

    private var source: Uri? = null

    /**
     * Looks at the file the user picked and works out which way the conversion
     * goes. Read from the bytes, not the extension: a file named .doc is very
     * often a .docx, and picking the wrong reader turns a working conversion
     * into a parse error.
     */
    fun choose(uri: Uri) {
        source = uri
        viewModelScope.launch {
            val format = container.convertDocument.inspect(uri)
            _uiState.update {
                if (format == null) {
                    it.copy(
                        stage = ConvertStage.FAILED,
                        error = "That is not a Word document or a PDF.",
                    )
                } else {
                    it.copy(
                        stage = ConvertStage.READY,
                        sourceName = container.storage.displayNameFor(uri),
                        sourceFormat = format,
                        error = null,
                    )
                }
            }
        }
    }

    fun convert() {
        val uri = source ?: return
        if (_uiState.value.stage == ConvertStage.WORKING) return
        _uiState.update { it.copy(stage = ConvertStage.WORKING, completed = 0, total = 0) }

        viewModelScope.launch {
            val outcome = container.convertDocument.convert(uri) { completed, total ->
                _uiState.update { it.copy(completed = completed, total = total) }
            }
            outcome
                .onSuccess { result ->
                    // A converted PDF joins the library; a .docx does not,
                    // because this app does not read those.
                    container.convertDocument.keep(result)
                    _uiState.update { it.copy(stage = ConvertStage.DONE, result = result) }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            stage = ConvertStage.FAILED,
                            error = error.message ?: "That document could not be converted.",
                        )
                    }
                }
        }
    }

    fun reset() {
        source = null
        _uiState.value = ConvertUiState()
    }

    fun shareUri(): Uri? = _uiState.value.result?.let {
        runCatching { container.storage.shareUri(it.file) }.getOrNull()
    }
}
