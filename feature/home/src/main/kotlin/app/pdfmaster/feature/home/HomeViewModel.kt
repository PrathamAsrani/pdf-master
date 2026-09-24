package app.pdfmaster.feature.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pdfmaster.core.billing.Feature
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.model.AppSettings
import app.pdfmaster.core.model.PageSize
import app.pdfmaster.core.model.PdfFile
import app.pdfmaster.core.model.Quality
import app.pdfmaster.core.model.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal data class HomeUiState(
    val documents: List<PdfFile> = emptyList(),
    val query: String = "",
    val settings: AppSettings = AppSettings(),
    /**
     * What saving an edited document costs, as the store words it — already in
     * the reader's own currency. Null until the store answers, and on a build
     * that cannot reach one.
     */
    val editPrice: String? = null,
) {
    val visibleDocuments: List<PdfFile>
        get() = if (query.isBlank()) {
            documents
        } else {
            documents.filter { it.name.contains(query.trim(), ignoreCase = true) }
        }

    val isEmpty: Boolean get() = documents.isEmpty()
}

internal class HomeViewModel(private val container: AppContainer) : ViewModel() {

    private val query = MutableStateFlow("")
    private val editPrice = MutableStateFlow<String?>(null)

    init {
        // Asked once, so About and the paywall quote the same figure.
        viewModelScope.launch {
            editPrice.value = runCatching {
                container.purchases.displayPrice(Feature.EDIT_PDF)
            }.getOrNull()
        }
    }

    val uiState: StateFlow<HomeUiState> = combine(
        container.documents.documents,
        query,
        container.settings.settings,
        editPrice,
    ) { documents, query, settings, price ->
        HomeUiState(documents = documents, query = query, settings = settings, editPrice = price)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    fun setQuery(value: String) {
        query.value = value
    }

    fun rename(id: String, name: String) = viewModelScope.launch {
        container.documents.rename(id, name)
    }

    fun delete(id: String) = viewModelScope.launch {
        container.documents.delete(id)
    }

    fun completeFirstRun() = viewModelScope.launch {
        container.settings.setFirstRunComplete()
    }

    fun setDefaultPageSize(pageSize: PageSize) = viewModelScope.launch {
        container.settings.setDefaultPageSize(pageSize)
    }

    fun setDefaultQuality(quality: Quality) = viewModelScope.launch {
        container.settings.setDefaultQuality(quality)
    }

    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch {
        container.settings.setThemeMode(mode)
    }

    suspend fun shareUri(document: PdfFile): Uri? = container.transfer.shareUri(document)

    /** True when the copy landed; the caller says so either way. */
    suspend fun saveAs(document: PdfFile, destination: Uri): Boolean =
        container.transfer.saveAs(document, destination)
}
