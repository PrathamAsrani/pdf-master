package app.pdfmaster.feature.organise

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.design.BlueprintTextField
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcon
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.ScreenHeader
import app.pdfmaster.core.design.SectionLabel
import app.pdfmaster.core.design.SegmentedControl
import app.pdfmaster.core.design.blueprint

/**
 * 25 Split. One document in, several out.
 *
 * The three modes are laid out as one segmented control and one panel, rather
 * than three screens, because they are three answers to a single question and
 * people try more than one before deciding.
 */
@Composable
internal fun SplitScreen(
    state: SplitUiState,
    onMode: (SplitMode) -> Unit,
    onRange: (Int, RangeEntry) -> Unit,
    onAddRange: () -> Unit,
    onRemoveRange: (Int) -> Unit,
    onTogglePage: (Int) -> Unit,
    onRun: () -> Unit,
    onBack: () -> Unit,
    page: suspend (Int, Int) -> android.graphics.Bitmap?,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg),
    ) {
        Column(modifier = Modifier.statusBarsPadding()) {
            ScreenHeader(
                title = stringResource(R.string.split_title),
                subtitle = state.document?.let {
                    stringResource(R.string.split_sub, it.name.removeSuffix(".pdf"), state.pageCount)
                },
                leading = {
                    GhostButton(text = stringResource(R.string.back), onClick = onBack, leading = PmIcons.ArrowLeft)
                },
            )
        }

        Box(modifier = Modifier.weight(1f)) {
            when {
                state.loading -> Unit
                state.pageCount <= 1 -> Text(
                    text = stringResource(R.string.split_single_page),
                    style = IndustryTheme.type.bodySmall,
                    color = colors.neutral700,
                    modifier = Modifier.padding(space.screen),
                )
                else -> Column(modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.padding(horizontal = space.screen, vertical = space.s4)) {
                        SectionLabel(text = stringResource(R.string.split_how))
                        Spacer(Modifier.height(space.s3))
                        // Resolved up here: SegmentedControl's label is a plain
                        // function and cannot call stringResource itself.
                        val modeLabels = mapOf(
                            SplitMode.RANGES to stringResource(R.string.split_mode_ranges),
                            SplitMode.EVERY_PAGE to stringResource(R.string.split_mode_every),
                            SplitMode.CHOSEN to stringResource(R.string.split_mode_chosen),
                        )
                        SegmentedControl(
                            options = SplitMode.entries.toList(),
                            selected = state.mode,
                            onSelect = onMode,
                            label = { modeLabels[it].orEmpty() },
                        )
                        Spacer(Modifier.height(space.s3))
                        Text(
                            text = when (state.mode) {
                                SplitMode.RANGES -> stringResource(R.string.split_ranges_help)
                                SplitMode.EVERY_PAGE -> stringResource(R.string.split_every_help, state.pageCount)
                                SplitMode.CHOSEN -> stringResource(R.string.split_chosen_help)
                            },
                            style = IndustryTheme.type.bodySmall,
                            color = colors.neutral700,
                        )
                    }
                    Hairline()

                    when (state.mode) {
                        SplitMode.RANGES -> RangeEditor(
                            state = state,
                            onRange = onRange,
                            onAddRange = onAddRange,
                            onRemoveRange = onRemoveRange,
                        )
                        SplitMode.EVERY_PAGE -> Box(Modifier.fillMaxSize())
                        SplitMode.CHOSEN -> PageChooser(
                            pageCount = state.pageCount,
                            chosen = state.chosen,
                            onToggle = onTogglePage,
                            page = page,
                        )
                    }
                }
            }
        }

        Column(modifier = Modifier.navigationBarsPadding()) {
            Hairline()
            Box(modifier = Modifier.padding(space.screen)) {
                PrimaryButton(
                    text = if (state.partCount == 1) {
                        stringResource(R.string.split_run_one)
                    } else {
                        stringResource(R.string.split_run, state.partCount)
                    },
                    onClick = onRun,
                    enabled = state.canRun,
                )
            }
        }
    }
}

@Composable
private fun RangeEditor(
    state: SplitUiState,
    onRange: (Int, RangeEntry) -> Unit,
    onAddRange: () -> Unit,
    onRemoveRange: (Int) -> Unit,
) {
    val space = IndustryTheme.space
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(space.screen),
    ) {
        state.ranges.forEachIndexed { index, entry ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(space.s3),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    BlueprintTextField(
                        value = entry.from,
                        onValueChange = { onRange(index, entry.copy(from = it.filter(Char::isDigit))) },
                        placeholder = stringResource(R.string.split_from),
                        numeric = true,
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                    BlueprintTextField(
                        value = entry.to,
                        onValueChange = { onRange(index, entry.copy(to = it.filter(Char::isDigit))) },
                        placeholder = stringResource(R.string.split_to),
                        numeric = true,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(space.touch)
                        .clickable(enabled = state.ranges.size > 1) { onRemoveRange(index) },
                    contentAlignment = Alignment.Center,
                ) {
                    PmIcon(
                        PmIcons.X,
                        tint = if (state.ranges.size > 1) {
                            IndustryTheme.colors.accent700
                        } else {
                            IndustryTheme.colors.neutral400
                        },
                        size = 18.dp,
                    )
                }
            }
            Spacer(Modifier.height(space.s3))
        }
        GhostButton(
            text = stringResource(R.string.split_add_range),
            onClick = onAddRange,
            leading = PmIcons.Plus,
        )
    }
}

@Composable
private fun PageChooser(
    pageCount: Int,
    chosen: Set<Int>,
    onToggle: (Int) -> Unit,
    page: suspend (Int, Int) -> android.graphics.Bitmap?,
) {
    val space = IndustryTheme.space
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = stringResource(R.string.split_chosen_count, chosen.size),
            style = IndustryTheme.type.caption,
            color = IndustryTheme.colors.neutral700,
            modifier = Modifier.padding(horizontal = space.screen, vertical = space.s2),
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 92.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(space.screen),
            horizontalArrangement = Arrangement.spacedBy(space.s3),
            verticalArrangement = Arrangement.spacedBy(space.s3),
        ) {
            items((1..pageCount).toList(), key = { it }) { number ->
                ChoosablePage(
                    number = number,
                    chosen = number in chosen,
                    onClick = { onToggle(number) },
                    page = page,
                )
            }
        }
    }
}

@Composable
private fun ChoosablePage(
    number: Int,
    chosen: Boolean,
    onClick: () -> Unit,
    page: suspend (Int, Int) -> android.graphics.Bitmap?,
) {
    val colors = IndustryTheme.colors
    val density = LocalDensity.current
    val widthPx = with(density) { 92.dp.roundToPx() }

    val bitmap by produceState<android.graphics.Bitmap?>(null, number) {
        value = runCatching { page(number - 1, widthPx) }.getOrNull()
    }
    val fade by animateFloatAsState(
        targetValue = if (bitmap != null) 1f else 0f,
        animationSpec = tween(220),
        label = "chooserFade",
    )

    Column(modifier = Modifier.clickable(onClick = onClick)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.72f)
                .background(colors.surface)
                .blueprint(
                    if (chosen) colors.accent else colors.divider,
                    corners = false,
                    borderWidth = if (chosen) 2.dp else 1.dp,
                ),
        ) {
            bitmap?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize().alpha(fade),
                )
            }
            if (chosen) {
                // A solid tick, because a coloured border alone is easy to miss
                // on a grid of pages that are mostly white anyway.
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(22.dp)
                        .background(colors.accent),
                    contentAlignment = Alignment.Center,
                ) {
                    PmIcon(PmIcons.Check, tint = colors.bg, size = 14.dp)
                }
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = "$number",
            style = IndustryTheme.type.caption,
            color = if (chosen) colors.accent else colors.neutral700,
        )
    }
}
