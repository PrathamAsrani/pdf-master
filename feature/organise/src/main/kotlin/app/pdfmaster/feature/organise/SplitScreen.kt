package app.pdfmaster.feature.organise

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.res.pluralStringResource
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
    onFileCount: (String) -> Unit,
    onPaintWith: (Int) -> Unit,
    onAssignPage: (Int) -> Unit,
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
                    stringResource(
                        R.string.split_subtitle,
                        it.name.removeSuffix(".pdf"),
                        pluralStringResource(R.plurals.page_count, state.pageCount, state.pageCount),
                    )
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
                        // Four modes will not fit one segmented row without
                        // truncating their labels, and a truncated label on the
                        // control that decides what the feature does is the one
                        // place it must not happen. Two rows of two instead.
                        ModeTiles(selected = state.mode, onSelect = onMode)
                        Spacer(Modifier.height(space.s3))
                        Text(
                            text = when (state.mode) {
                                SplitMode.RANGES -> stringResource(R.string.split_ranges_help)
                                SplitMode.EVERY_PAGE -> stringResource(R.string.split_every_help, state.pageCount)
                                SplitMode.CHOSEN -> stringResource(R.string.split_chosen_help)
                                SplitMode.INTO_FILES -> stringResource(R.string.split_into_help, state.pageCount)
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
                        SplitMode.INTO_FILES -> IntoFilesEditor(
                            state = state,
                            onFileCount = onFileCount,
                            onPaintWith = onPaintWith,
                            onAssignPage = onAssignPage,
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

/** The four modes, two to a row, each label shown in full. */
@Composable
private fun ModeTiles(selected: SplitMode, onSelect: (SplitMode) -> Unit) {
    val space = IndustryTheme.space
    val labels = listOf(
        SplitMode.RANGES to stringResource(R.string.split_mode_ranges),
        SplitMode.EVERY_PAGE to stringResource(R.string.split_mode_every),
        SplitMode.CHOSEN to stringResource(R.string.split_mode_chosen),
        SplitMode.INTO_FILES to stringResource(R.string.split_mode_into),
    )
    Column(verticalArrangement = Arrangement.spacedBy(space.s2)) {
        labels.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(space.s2)) {
                row.forEach { (mode, label) ->
                    ModeTile(
                        label = label,
                        selected = mode == selected,
                        onClick = { onSelect(mode) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ModeTile(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = IndustryTheme.colors
    val tint by animateColorAsState(
        targetValue = if (selected) colors.bg else colors.text,
        animationSpec = tween(160),
        label = "modeTint",
    )
    Box(
        modifier = modifier
            .height(40.dp)
            .then(
                // The chosen mode is the one filled object here, which is the
                // same language the primary button uses.
                if (selected) Modifier.background(colors.accent)
                else Modifier.blueprint(colors.divider, corners = false)
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label.uppercase(), style = IndustryTheme.type.label, color = tint)
    }
}

/**
 * Multi-split: how many documents, then which page goes in which.
 *
 * The count is asked for first because it decides everything after it, and it
 * is checked as it is typed — more files than pages, or none at all, is refused
 * on the spot rather than at the end when the work is done.
 *
 * Assignment works like a paint bucket: pick the file being filled, then tap
 * pages into it. Cycling a page through every file on tap would be fewer parts
 * but unusable at ten files, and the pages start dealt out evenly so a document
 * can be split in two taps without assigning anything at all.
 */
@Composable
private fun IntoFilesEditor(
    state: SplitUiState,
    onFileCount: (String) -> Unit,
    onPaintWith: (Int) -> Unit,
    onAssignPage: (Int) -> Unit,
    page: suspend (Int, Int) -> android.graphics.Bitmap?,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = space.screen, vertical = space.s3),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(space.s3),
        ) {
            Text(
                text = stringResource(R.string.split_how_many),
                style = IndustryTheme.type.bodySmall,
                color = colors.text,
            )
            Box(modifier = Modifier.width(90.dp)) {
                BlueprintTextField(
                    value = state.fileCountText,
                    onValueChange = onFileCount,
                    placeholder = "2",
                    numeric = true,
                )
            }
        }

        state.fileCountProblem?.let { problem ->
            Text(
                text = when (problem) {
                    FileCountProblem.TOO_FEW -> stringResource(R.string.split_too_few)
                    FileCountProblem.TOO_MANY ->
                        stringResource(R.string.split_too_many, state.pageCount)
                },
                style = IndustryTheme.type.bodySmall,
                color = colors.accent700,
                modifier = Modifier.padding(horizontal = space.screen, vertical = space.s1),
            )
        }

        if (!state.fileCountValid) return@Column

        Hairline()
        // Which file is being filled. Numbered, because they are written out in
        // this order and the names will say so.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = space.screen, vertical = space.s3),
            horizontalArrangement = Arrangement.spacedBy(space.s2),
        ) {
            for (file in 0 until state.fileCount) {
                val pages = state.fileOfPage.count { it == file }
                FileChip(
                    label = stringResource(
                        R.string.split_file_chip,
                        file + 1,
                        pluralStringResource(R.plurals.page_count, pages, pages),
                    ),
                    selected = file == state.paintingFile,
                    empty = pages == 0,
                    onClick = { onPaintWith(file) },
                )
            }
        }
        if (!state.everyFileUsed) {
            Text(
                text = stringResource(R.string.split_empty_file),
                style = IndustryTheme.type.bodySmall,
                color = colors.accent700,
                modifier = Modifier.padding(horizontal = space.screen),
            )
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 92.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(space.screen),
            horizontalArrangement = Arrangement.spacedBy(space.s3),
            verticalArrangement = Arrangement.spacedBy(space.s3),
        ) {
            items((0 until state.pageCount).toList(), key = { it }) { index ->
                AssignedPage(
                    pageIndex = index,
                    file = state.fileOfPage.getOrElse(index) { 0 },
                    inPaintedFile = state.fileOfPage.getOrElse(index) { 0 } == state.paintingFile,
                    onClick = { onAssignPage(index) },
                    page = page,
                )
            }
        }
    }
}

@Composable
private fun FileChip(label: String, selected: Boolean, empty: Boolean, onClick: () -> Unit) {
    val colors = IndustryTheme.colors
    Box(
        modifier = Modifier
            .then(
                if (selected) Modifier.background(colors.accent)
                // An empty file is marked before it becomes an error at the end.
                else Modifier.blueprint(if (empty) colors.accent700 else colors.divider, corners = false)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = IndustryTheme.space.s3, vertical = IndustryTheme.space.s2),
    ) {
        Text(
            text = label,
            style = IndustryTheme.type.label,
            color = if (selected) colors.bg else colors.text,
        )
    }
}

@Composable
private fun AssignedPage(
    pageIndex: Int,
    file: Int,
    inPaintedFile: Boolean,
    onClick: () -> Unit,
    page: suspend (Int, Int) -> android.graphics.Bitmap?,
) {
    val colors = IndustryTheme.colors
    val density = LocalDensity.current
    val widthPx = with(density) { 92.dp.roundToPx() }

    val bitmap by produceState<android.graphics.Bitmap?>(null, pageIndex) {
        value = runCatching { page(pageIndex, widthPx) }.getOrNull()
    }
    val fade by animateFloatAsState(
        targetValue = if (bitmap != null) 1f else 0f,
        animationSpec = tween(220),
        label = "assignedFade",
    )

    Column(modifier = Modifier.clickable(onClick = onClick)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.72f)
                .background(colors.surface)
                .blueprint(
                    if (inPaintedFile) colors.accent else colors.divider,
                    corners = false,
                    borderWidth = if (inPaintedFile) 2.dp else 1.dp,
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
            // The file this page will end up in, on the page itself: with ten
            // thumbnails on screen, a legend somewhere else is no use.
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .background(if (inPaintedFile) colors.accent else colors.accent700)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            ) {
                Text(text = "${file + 1}", style = IndustryTheme.type.label, color = colors.bg)
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = "${pageIndex + 1}",
            style = IndustryTheme.type.caption,
            color = colors.neutral700,
        )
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
