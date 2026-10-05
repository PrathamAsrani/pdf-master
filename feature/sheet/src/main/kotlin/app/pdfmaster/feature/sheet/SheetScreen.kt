package app.pdfmaster.feature.sheet

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.design.BlueprintSpinner
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IconFrameButton
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.ScreenHeader
import app.pdfmaster.core.design.blueprint
import kotlinx.coroutines.launch

/**
 * Reading a spreadsheet: Excel, a Google Sheets download, CSV or TSV.
 *
 * Laid out as every spreadsheet app is, so nothing has to be learned: the
 * grid in the middle with its letters and numbers, the sheet tabs along the
 * bottom, and a bar above the grid that shows the tapped cell in full — the
 * one thing a narrow phone screen otherwise hides.
 */
@Composable
internal fun SheetScreen(
    state: SheetUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onSelectSheet: (Int) -> Unit,
    onSelectCell: (CellRef?) -> Unit,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding(),
    ) {
        val sheet = state.sheet
        ScreenHeader(
            title = when {
                state.isLoading -> stringResource(R.string.sheet_opening)
                else -> state.name.ifEmpty { stringResource(R.string.sheet_title_fallback) }
            },
            subtitle = sheet?.let {
                stringResource(R.string.sheet_summary, readableSize(state.sizeBytes), it.rows.size, it.columnCount)
            },
            leading = { GhostButton(text = stringResource(R.string.back), onClick = onBack) },
        )

        when {
            state.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { BlueprintSpinner() }
            state.error != null -> Column(Modifier.padding(space.screen)) {
                Text(stringResource(R.string.sheet_failed_title), style = IndustryTheme.type.title, color = colors.text)
                Spacer(Modifier.height(space.s2))
                Text(state.error, style = IndustryTheme.type.body, color = colors.accent700)
                Spacer(Modifier.height(space.s6))
                PrimaryButton(text = stringResource(R.string.sheet_retry), onClick = onRetry)
            }
            sheet != null -> {
                state.workbook.notes.forEach { note ->
                    Text(
                        note,
                        style = IndustryTheme.type.caption,
                        color = colors.neutral700,
                        modifier = Modifier.padding(horizontal = space.screen, vertical = space.s1),
                    )
                }
                val viewport = remember(state.sheetIndex) { SheetViewport() }
                val scope = rememberCoroutineScope()
                CellBar(state, onZoom = { factor ->
                    scope.launch { viewport.zoom.animateTo((viewport.zoom.value * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)) }
                })
                Hairline()
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (sheet.isEmpty && sheet.layout.merges.isEmpty()) {
                        Text(
                            stringResource(R.string.sheet_empty),
                            style = IndustryTheme.type.body,
                            color = colors.neutral700,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    } else {
                        SheetGrid(sheet, state.selected, onSelectCell, viewport, Modifier.fillMaxSize())
                    }
                }
                if (state.workbook.sheets.size > 1) {
                    Hairline()
                    SheetTabs(state, onSelectSheet)
                } else {
                    Spacer(Modifier.navigationBarsPadding())
                }
            }
        }
    }
}

/** The tapped cell's name and everything in it, with zoom at the end. */
@Composable
private fun CellBar(state: SheetUiState, onZoom: (Float) -> Unit) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(horizontal = space.screen, vertical = space.s1),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space.s3),
    ) {
        Text(
            state.selected?.name ?: "",
            style = IndustryTheme.type.labelLarge,
            color = colors.accent700,
            modifier = Modifier.width(48.dp),
        )
        val text = when {
            state.selected == null -> stringResource(R.string.sheet_tap_hint)
            state.selectedText.isNullOrEmpty() -> stringResource(R.string.sheet_cell_empty)
            else -> state.selectedText.orEmpty()
        }
        Text(
            text,
            style = IndustryTheme.type.bodySmall,
            color = if (state.selectedText.isNullOrEmpty()) colors.neutral700 else colors.text,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .heightIn(max = 64.dp)
                .verticalScroll(rememberScrollState()),
        )
        IconFrameButton(PmIcons.Plus, stringResource(R.string.sheet_zoom_in), onClick = { onZoom(ZOOM_STEP) }, size = 40.dp)
        IconFrameButton(PmIcons.Minus, stringResource(R.string.sheet_zoom_out), onClick = { onZoom(1 / ZOOM_STEP) }, size = 40.dp)
    }
}

/** Sheet tabs along the bottom, as in Excel and Sheets. The open one is filled. */
@Composable
private fun SheetTabs(state: SheetUiState, onSelect: (Int) -> Unit) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = space.screen, vertical = space.s2),
        horizontalArrangement = Arrangement.spacedBy(space.s2),
    ) {
        state.workbook.sheets.forEachIndexed { index, sheet ->
            val selected = index == state.sheetIndex
            Box(
                modifier = Modifier
                    .heightIn(min = space.touch)
                    .then(if (selected) Modifier.background(colors.accent) else Modifier.blueprint(colors.divider, corners = false))
                    .clickable { onSelect(index) }
                    .padding(horizontal = space.s4),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    sheet.name,
                    style = IndustryTheme.type.labelLarge,
                    color = if (selected) colors.bg else colors.text,
                    maxLines = 1,
                )
            }
        }
    }
}

private fun readableSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 -> String.format(java.util.Locale.getDefault(), "%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}

private const val ZOOM_STEP = 1.25f
