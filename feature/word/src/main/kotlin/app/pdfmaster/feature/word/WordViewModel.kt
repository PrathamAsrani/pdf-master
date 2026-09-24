package app.pdfmaster.feature.word

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.model.DocBlock
import app.pdfmaster.core.model.DocumentFormat
import app.pdfmaster.core.model.PageSetup
import app.pdfmaster.core.model.TextRun
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * How the document is put on screen.
 *
 * [PAGE] is the sheet the document is set on, to scale, which is the only way to
 * see whether the margins, rules and alignment are where the author put them.
 * [REFLOW] throws the sheet away and sets the text to the width of the phone at a
 * size that can be read, keeping every relative size, weight and colour. Both are
 * needed: the first answers "is this right?", the second "what does it say?".
 */
enum class WordLayout { PAGE, REFLOW }

/** One sheet's worth of blocks. Sheets are separated by the document's page breaks. */
internal data class WordSheet(val blocks: List<DocBlock>)

internal data class WordUiState(
    val isLoading: Boolean = true,
    val name: String = "",
    val format: DocumentFormat? = null,
    val sizeBytes: Long = 0L,
    val page: PageSetup = PageSetup(),
    val sheets: List<WordSheet> = emptyList(),
    val bitmaps: List<Bitmap?> = emptyList(),
    /** What the reader could not carry, shown rather than hidden. */
    val notes: List<String> = emptyList(),
    val layout: WordLayout = WordLayout.PAGE,
    /**
     * The size most of the body text is set at. Reflow scales everything by the
     * ratio that makes *this* readable, so a 16pt name stays proportionally
     * larger than the 10pt body it sits above.
     */
    val bodySizePt: Float = DEFAULT_BODY_SIZE_PT,
    val error: String? = null,
) {
    val paragraphCount: Int get() = sheets.sumOf { sheet -> sheet.blocks.count { it is DocBlock.Text } }
}

internal const val DEFAULT_BODY_SIZE_PT = 11f

internal class WordViewModel(
    private val container: AppContainer,
    private val source: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow(WordUiState())
    val uiState: StateFlow<WordUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    private fun load() {
        viewModelScope.launch {
            container.wordDocuments.open(source)
                .onSuccess { opened ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            name = opened.name,
                            format = opened.format,
                            sizeBytes = opened.sizeBytes,
                            page = opened.document.page,
                            sheets = opened.document.blocks.intoSheets(),
                            bitmaps = opened.bitmaps,
                            notes = opened.document.notes,
                            bodySizePt = opened.document.blocks.bodySizePt(),
                            error = null,
                        )
                    }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = error.message ?: "That document could not be opened.",
                        )
                    }
                }
        }
    }

    fun setLayout(layout: WordLayout) = _uiState.update { it.copy(layout = layout) }

    fun retry() {
        _uiState.value = WordUiState()
        load()
    }
}

/**
 * Splits the block list on its page breaks.
 *
 * A Word document has no pages until something lays it out, but the breaks it
 * carries are real, and a document converted from a PDF has one per original
 * page. Showing them as separate sheets is what makes a two-page résumé look
 * like two pages instead of one long scroll.
 */
private fun List<DocBlock>.intoSheets(): List<WordSheet> {
    val sheets = mutableListOf<WordSheet>()
    var current = mutableListOf<DocBlock>()
    for (block in this) {
        if (block is DocBlock.PageBreak) {
            if (current.isNotEmpty()) sheets += WordSheet(current)
            current = mutableListOf()
        } else {
            current += block
        }
    }
    if (current.isNotEmpty()) sheets += WordSheet(current)
    return sheets.ifEmpty { listOf(WordSheet(emptyList())) }
}

/**
 * The size most of this document's text is set at, weighted by how much text is
 * set at each size — the commonest size and the commonest run are not the same
 * thing in a document that is mostly headings.
 */
private fun List<DocBlock>.bodySizePt(): Float {
    val weights = mutableMapOf<Int, Int>()
    for (block in this) {
        val runs = when (block) {
            is DocBlock.Text -> block.runs
            is DocBlock.Table -> block.rows.flatten().flatten()
            else -> emptyList()
        }
        for (run in runs) {
            val size = run.sizePt
            if (size <= 0f || run.text.isBlank()) continue
            val bucket = Math.round(size * 2)
            weights[bucket] = (weights[bucket] ?: 0) + run.text.length
        }
    }
    val bucket = weights.maxByOrNull { it.value }?.key ?: return DEFAULT_BODY_SIZE_PT
    return (bucket / 2f).coerceIn(4f, 48f)
}

/** A run's size, falling back to the document's body size when it never said. */
/**
 * The run's own size, or the size its paragraph is set at.
 *
 * The fallback must be the *paragraph style's* size, not the document's body
 * size. A .docx written by Word or Google Docs puts a heading's size and weight
 * in `styles.xml` and leaves the runs bare, so a run-size fallback to body size
 * drew every one of those headings at body size — a document that looked like
 * it had no headings at all.
 */
internal fun TextRun.sizeOr(styleSizePt: Float): Float = if (sizePt > 0f) sizePt else styleSizePt
