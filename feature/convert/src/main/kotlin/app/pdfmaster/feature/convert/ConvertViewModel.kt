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
    /** Which target the user picked, where there is more than one. */
    val chosenTarget: DocumentFormat? = null,
) {
    /**
     * What the chosen file can become.
     *
     * A PDF can go two ways now, so this is a list rather than an answer: only
     * the source decides how many there are, and the user decides between them.
     */
    val targetOptions: List<DocumentFormat>
        get() = when (sourceFormat) {
            DocumentFormat.PDF ->
                listOf(DocumentFormat.DOCX, DocumentFormat.PPTX, DocumentFormat.XLSX)
            DocumentFormat.DOC, DocumentFormat.DOCX,
            DocumentFormat.PPTX, DocumentFormat.XLSX -> listOf(DocumentFormat.PDF)
            null -> emptyList()
        }

    /** What it will become: the one option, or the one that was picked. */
    val targetFormat: DocumentFormat?
        get() = chosenTarget ?: targetOptions.singleOrNull()

    val needsChoice: Boolean get() = targetOptions.size > 1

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
                        error = "That is not a Word, PowerPoint or Excel file, or a PDF.",
                    )
                } else {
                    it.copy(
                        stage = ConvertStage.READY,
                        sourceName = container.storage.displayNameFor(uri),
                        sourceFormat = format,
                        chosenTarget = null,
                        error = null,
                    )
                }
            }
        }
    }

    /** Picks between Word and PowerPoint when the source is a PDF. */
    fun chooseTarget(format: DocumentFormat) {
        _uiState.update { it.copy(chosenTarget = format) }
    }

    fun convert() {
        val uri = source ?: return
        val state = _uiState.value
        if (state.stage == ConvertStage.WORKING) return
        val target = state.targetFormat ?: return
        _uiState.update { it.copy(stage = ConvertStage.WORKING, completed = 0, total = 0) }

        viewModelScope.launch {
            val progress = { completed: Int, total: Int ->
                _uiState.update { it.copy(completed = completed, total = total) }
                Unit
            }
            // PDF to PowerPoint is its own entry point; everything else is
            // decided from the source's own bytes.
            val outcome = when (target) {
                DocumentFormat.PPTX -> container.convertDocument.pdfToPresentation(uri, progress)
                DocumentFormat.XLSX -> container.convertDocument.pdfToSpreadsheet(uri, progress)
                else -> container.convertDocument.convert(uri, progress)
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
