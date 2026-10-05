package app.pdfmaster.feature.sheet

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.model.Workbook
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A cell the reader tapped, by zero-based row and column. */
internal data class CellRef(val row: Int, val column: Int) {
    /** "B7". */
    val name: String get() = SheetGeometry.columnName(column) + (row + 1)
}

internal data class SheetUiState(
    val isLoading: Boolean = true,
    val name: String = "",
    val sizeBytes: Long = 0,
    val workbook: Workbook = Workbook(),
    val sheetIndex: Int = 0,
    val selected: CellRef? = null,
    val error: String? = null,
) {
    val sheet get() = workbook.sheets.getOrNull(sheetIndex)

    /** What the tapped cell holds, in full — the text a narrow column cuts off. */
    val selectedText: String?
        get() = selected?.let { sheet?.rows?.getOrNull(it.row)?.getOrNull(it.column)?.text }
}

/**
 * The sheet viewer. Reading only: the grid's scroll and zoom are gesture
 * scratch in the composable; which sheet and which cell are state here.
 */
internal class SheetViewModel(
    private val container: AppContainer,
    private val source: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SheetUiState())
    val uiState: StateFlow<SheetUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun retry() {
        _uiState.value = SheetUiState()
        load()
    }

    fun selectSheet(index: Int) = _uiState.update {
        if (index !in it.workbook.sheets.indices) it else it.copy(sheetIndex = index, selected = null)
    }

    fun selectCell(cell: CellRef?) = _uiState.update { it.copy(selected = cell) }

    private fun load() {
        viewModelScope.launch {
            container.spreadsheets.open(source)
                .onSuccess { opened ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            name = opened.name,
                            sizeBytes = opened.sizeBytes,
                            workbook = opened.workbook,
                            sheetIndex = opened.workbook.activeSheet.coerceIn(0, opened.workbook.sheets.lastIndex),
                        )
                    }
                }
                .onFailure { failure ->
                    _uiState.update { it.copy(isLoading = false, error = failure.message ?: "That file could not be opened.") }
                }
        }
    }
}
