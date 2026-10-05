package app.pdfmaster.feature.organise

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.data.ProtectPdfException
import app.pdfmaster.core.data.ProtectPdfUseCase
import app.pdfmaster.core.data.ProtectProblem
import app.pdfmaster.core.model.PdfFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What is wrong with what has been typed, for the screen to put into words. */
internal enum class PasswordProblem { TOO_SHORT, MISMATCH }

internal data class ProtectUiState(
    val document: PdfFile? = null,
    val password: String = "",
    val confirm: String = "",
    val busy: Boolean = false,
    val problem: ProtectProblem? = null,
    val saved: List<PdfFile> = emptyList(),
) {
    val passwordProblem: PasswordProblem?
        get() = when {
            password.length < ProtectPdfUseCase.MIN_PASSWORD -> PasswordProblem.TOO_SHORT
            confirm != password -> PasswordProblem.MISMATCH
            else -> null
        }

    val canProtect: Boolean get() = document != null && !busy && passwordProblem == null
}

/** Protect PDF: two matching passwords, then a protected copy in the library. */
internal class ProtectViewModel(private val container: AppContainer, documentId: String) : ViewModel() {

    private val _uiState = MutableStateFlow(ProtectUiState(document = container.documents.byId(documentId)))
    val uiState: StateFlow<ProtectUiState> = _uiState.asStateFlow()

    fun setPassword(value: String) = _uiState.update { it.copy(password = value, problem = null) }
    fun setConfirm(value: String) = _uiState.update { it.copy(confirm = value, problem = null) }

    fun protect() {
        val state = _uiState.value
        val document = state.document ?: return
        if (!state.canProtect) return
        _uiState.update { it.copy(busy = true) }
        viewModelScope.launch {
            container.protectPdf.protect(document, state.password).fold(
                // The passwords are cleared as soon as they have been used.
                onSuccess = { saved -> _uiState.update { it.copy(busy = false, saved = listOf(saved), password = "", confirm = "") } },
                onFailure = { error ->
                    val problem = (error as? ProtectPdfException)?.problem ?: ProtectProblem.UNREADABLE
                    _uiState.update { it.copy(busy = false, problem = problem) }
                },
            )
        }
    }

    fun rename(document: PdfFile, name: String) {
        viewModelScope.launch {
            container.documents.rename(document.id, name)
            val updated = container.documents.byId(document.id) ?: return@launch
            _uiState.update { s -> s.copy(saved = s.saved.map { if (it.id == updated.id) updated else it }) }
        }
    }

    fun clearSaved() = _uiState.update { it.copy(saved = emptyList()) }
}
