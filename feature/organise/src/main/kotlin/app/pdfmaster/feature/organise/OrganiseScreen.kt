package app.pdfmaster.feature.organise

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.PinnableContainer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.data.MergePage
import app.pdfmaster.core.data.MergeSource
import app.pdfmaster.core.design.BlueprintSpinner
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IconFrameButton
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcon
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.ScreenHeader
import app.pdfmaster.core.design.SectionLabel
import app.pdfmaster.core.design.blueprint

/** Which of the two choice sheets is up. */
private enum class OrganiseSheet { ADD, SORT }

/**
 * 30 Organize PDF.
 *
 * Shaped after the tools people already know — iLovePDF's and Smallpdf's
 * Organize, Acrobat's Organize Pages, PDF Arranger on the desktop: a grid of
 * every page, select by tapping, act on the selection from one bar, drag to
 * move, add from a file or a blank sheet. Two things differ on a phone:
 *
 * - **Drag starts on a long press.** A plain drag scrolls; a document of a
 *   hundred pages has to scroll, and a grid that grabs every touch cannot.
 * - **Actions live in one bar, not on each tile.** Four buttons on a 100dp
 *   thumbnail leave no thumbnail, and an X that deletes on one tap is how
 *   pages go missing.
 *
 * The page numbers under the tiles are ordering guides and are never written
 * into the file.
 */
@Composable
internal fun OrganiseScreen(
    state: OrganiseUiState,
    onBack: () -> Unit,
    onToggle: (String) -> Unit,
    onSelectAll: () -> Unit,
    onMove: (Int, Int) -> Unit,
    onRotate: (Int) -> Unit,
    onDelete: () -> Unit,
    onDuplicate: () -> Unit,
    onUndo: () -> Unit,
    onAddPdf: () -> Unit,
    onAddPictures: () -> Unit,
    onAddBlank: () -> Unit,
    onReverse: () -> Unit,
    onDuplex: () -> Unit,
    onReset: () -> Unit,
    onSave: () -> Unit,
    preview: suspend (MergePage, Int) -> Bitmap?,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space
    var sheet by remember { mutableStateOf<OrganiseSheet?>(null) }
    val ready = !state.loading && state.problem == null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg),
    ) {
        Column(modifier = Modifier.statusBarsPadding()) {
            ScreenHeader(
                title = stringResource(R.string.organise_title),
                subtitle = when {
                    !ready -> state.document?.name?.removeSuffix(".pdf")
                    state.selected.isNotEmpty() -> stringResource(R.string.organise_selected, state.selected.size)
                    else -> pluralStringResource(R.plurals.page_count, state.pages.size, state.pages.size) +
                        " · " + stringResource(R.string.organise_hint)
                },
                leading = {
                    GhostButton(text = stringResource(R.string.back), onClick = onBack, leading = PmIcons.ArrowLeft)
                },
                trailing = if (ready) {
                    {
                        IconFrameButton(
                            icon = PmIcons.Undo,
                            contentDescription = stringResource(R.string.organise_undo),
                            onClick = onUndo,
                            enabled = state.canUndo,
                            tint = if (state.canUndo) colors.accent700 else colors.neutral400,
                        )
                    }
                } else null,
            )
        }

        if (ready) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = space.screen),
                horizontalArrangement = Arrangement.spacedBy(space.s4),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GhostButton(
                    text = stringResource(if (state.allSelected) R.string.organise_select_none else R.string.organise_select_all),
                    onClick = onSelectAll,
                )
                Spacer(Modifier.weight(1f))
                GhostButton(
                    text = stringResource(R.string.organise_add),
                    onClick = { sheet = OrganiseSheet.ADD },
                    leading = PmIcons.Plus,
                    enabled = !state.busy,
                )
                GhostButton(
                    text = stringResource(R.string.organise_sort),
                    onClick = { sheet = OrganiseSheet.SORT },
                    leading = PmIcons.Grid,
                    enabled = !state.busy && state.pages.size > 1,
                )
            }
            Hairline()
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.loading || (state.busy && state.pages.isEmpty()) ->
                    BlueprintSpinner(modifier = Modifier.align(Alignment.Center))
                state.problem != null -> Text(
                    text = stringResource(
                        when (state.problem) {
                            OrganiseProblem.GONE -> R.string.organise_gone
                            OrganiseProblem.LOCKED -> R.string.organise_locked
                            OrganiseProblem.UNREADABLE -> R.string.organise_unreadable
                        }
                    ),
                    style = IndustryTheme.type.body,
                    color = colors.accent700,
                    modifier = Modifier.padding(space.screen),
                )
                else -> PageGrid(
                    pages = state.pages,
                    sources = state.sources,
                    selected = state.selected,
                    onToggle = onToggle,
                    onMove = onMove,
                    onAdd = { sheet = OrganiseSheet.ADD },
                    preview = preview,
                )
            }
            if (state.busy && state.pages.isNotEmpty()) {
                BlueprintSpinner(modifier = Modifier.align(Alignment.Center))
            }
        }

        if (ready) {
            Column(modifier = Modifier.navigationBarsPadding()) {
                Hairline()
                if (state.selected.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = space.s2),
                    ) {
                        BarAction(PmIcons.RotateCw, stringResource(R.string.organise_rotate_left), mirrored = true) { onRotate(-1) }
                        BarAction(PmIcons.RotateCw, stringResource(R.string.organise_rotate_right)) { onRotate(1) }
                        BarAction(PmIcons.Copy, stringResource(R.string.organise_duplicate), onClick = onDuplicate)
                        BarAction(PmIcons.Trash, stringResource(R.string.organise_delete), onClick = onDelete)
                    }
                    Hairline()
                }
                Column(modifier = Modifier.padding(space.screen)) {
                    if (!state.changed) {
                        Text(
                            text = stringResource(R.string.organise_unchanged),
                            style = IndustryTheme.type.caption,
                            color = colors.neutral700,
                        )
                        Spacer(Modifier.height(space.s2))
                    }
                    PrimaryButton(
                        text = pluralStringResource(R.plurals.organise_save, state.pages.size, state.pages.size),
                        onClick = onSave,
                        enabled = state.canSave,
                    )
                }
            }
        }
    }

    when (sheet) {
        OrganiseSheet.ADD -> ChoiceSheet(
            title = stringResource(
                if (state.selected.isEmpty()) R.string.organise_add_title_end else R.string.organise_add_title_after
            ),
            choices = listOf(
                Choice(PmIcons.FileText, stringResource(R.string.organise_add_pdf), stringResource(R.string.organise_add_pdf_body), onAddPdf),
                Choice(PmIcons.Image, stringResource(R.string.organise_add_pictures), stringResource(R.string.organise_add_pictures_body), onAddPictures),
                Choice(PmIcons.Plus, stringResource(R.string.organise_add_blank), stringResource(R.string.organise_add_blank_body), onAddBlank),
            ),
            onDismiss = { sheet = null },
        )
        OrganiseSheet.SORT -> ChoiceSheet(
            title = stringResource(R.string.organise_sort_title),
            choices = listOf(
                Choice(PmIcons.RotateCw, stringResource(R.string.organise_reverse), stringResource(R.string.organise_reverse_body), onReverse),
                Choice(PmIcons.Files, stringResource(R.string.organise_duplex), stringResource(R.string.organise_duplex_body), onDuplex),
                Choice(PmIcons.Undo, stringResource(R.string.organise_reset), stringResource(R.string.organise_reset_body), onReset),
            ),
            onDismiss = { sheet = null },
        )
        null -> Unit
    }
}

/** One action in the selection bar: an icon over a label, sharing the width. */
@Composable
private fun RowScope.BarAction(
    icon: ImageVector,
    label: String,
    mirrored: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = IndustryTheme.colors
    Column(
        modifier = Modifier
            .weight(1f)
            .clickable(onClick = onClick)
            .padding(vertical = IndustryTheme.space.s3),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PmIcon(
            icon,
            tint = colors.accent700,
            size = 20.dp,
            modifier = if (mirrored) Modifier.graphicsLayer { scaleX = -1f } else Modifier,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = label.uppercase(),
            style = IndustryTheme.type.label,
            color = colors.accent700,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * The page grid, with hold-and-drag reordering.
 *
 * The drag is detected on the tile, not on the grid: the grid's own scrolling
 * sits between the two and would take the gesture first, cancelling every
 * drag. The finger is tracked in the grid's coordinates, hit-tested against
 * the visible items, and the move is committed once on release; a drag that
 * is cancelled or released over nothing puts the page back where it was. Near
 * the top or bottom edge the grid scrolls, so a page can travel the whole
 * document in one drag — the dragged tile is pinned so scrolling it out of
 * view does not end the gesture.
 */
@Composable
private fun PageGrid(
    pages: List<MergePage>,
    sources: List<MergeSource>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onMove: (Int, Int) -> Unit,
    onAdd: () -> Unit,
    preview: suspend (MergePage, Int) -> Bitmap?,
) {
    val space = IndustryTheme.space
    val gridState = rememberLazyGridState()
    val density = LocalDensity.current
    val edge = with(density) { 64.dp.toPx() }
    val step = with(density) { 14.dp.toPx() }

    var dragIndex by remember { mutableIntStateOf(-1) }
    var dropIndex by remember { mutableIntStateOf(-1) }
    var dragPosition by remember { mutableStateOf(Offset.Zero) }
    var autoScroll by remember { mutableFloatStateOf(0f) }
    val currentPages by rememberUpdatedState(pages)

    LaunchedEffect(dragIndex >= 0) {
        while (dragIndex >= 0) {
            if (autoScroll != 0f) {
                gridState.scrollBy(autoScroll)
                pageAt(gridState, dragPosition, currentPages.size).takeIf { it >= 0 }?.let { dropIndex = it }
            }
            withFrameNanos { }
        }
    }

    val drag = remember(gridState) {
        object : TileDrag {
            override fun start(id: String, local: Offset) {
                val item = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id } ?: return
                dragIndex = currentPages.indexOfFirst { it.id == id }
                dropIndex = dragIndex
                dragPosition = Offset(item.offset.x + local.x, item.offset.y + local.y)
            }

            override fun move(amount: Offset) {
                if (dragIndex < 0) return
                dragPosition += amount
                pageAt(gridState, dragPosition, currentPages.size).takeIf { it >= 0 }?.let { dropIndex = it }
                val height = gridState.layoutInfo.viewportSize.height.toFloat()
                autoScroll = when {
                    dragPosition.y < edge -> -step
                    dragPosition.y > height - edge -> step
                    else -> 0f
                }
            }

            override fun end(commit: Boolean) {
                val page = currentPages.getOrNull(dragIndex)
                if (commit && page != null) {
                    // A hold without travel selects, as a tap does.
                    if (dropIndex == dragIndex) onToggle(page.id) else if (dropIndex >= 0) onMove(dragIndex, dropIndex)
                }
                dragIndex = -1; dropIndex = -1; autoScroll = 0f
            }
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(space.screen),
        horizontalArrangement = Arrangement.spacedBy(space.s3),
        verticalArrangement = Arrangement.spacedBy(space.s4),
    ) {
        itemsIndexed(pages, key = { _, page -> page.id }) { index, page ->
            PageTile(
                page = page,
                number = index + 1,
                sources = sources,
                selected = page.id in selected,
                dragging = index == dragIndex,
                dropTarget = dragIndex >= 0 && index == dropIndex && dropIndex != dragIndex,
                onClick = { onToggle(page.id) },
                drag = drag,
                preview = preview,
                modifier = Modifier.animateItem(),
            )
        }
        item(key = "add") { AddTile(onClick = onAdd) }
    }
}

/** What a tile tells the grid while it is being dragged. */
private interface TileDrag {
    /** [local] is the touch point within the tile. */
    fun start(id: String, local: Offset)
    fun move(amount: Offset)

    /** [commit] is false when the gesture was cancelled: the page stays put. */
    fun end(commit: Boolean)
}

/** The page under [offset] in the grid's own coordinates, or -1. */
private fun pageAt(state: LazyGridState, offset: Offset, pageCount: Int): Int =
    state.layoutInfo.visibleItemsInfo.firstOrNull { item ->
        offset.x >= item.offset.x && offset.x < item.offset.x + item.size.width &&
            offset.y >= item.offset.y && offset.y < item.offset.y + item.size.height
    }?.index?.takeIf { it < pageCount } ?: -1

@Composable
private fun PageTile(
    page: MergePage,
    number: Int,
    sources: List<MergeSource>,
    selected: Boolean,
    dragging: Boolean,
    dropTarget: Boolean,
    onClick: () -> Unit,
    drag: TileDrag,
    preview: suspend (MergePage, Int) -> Bitmap?,
    modifier: Modifier = Modifier,
) {
    val colors = IndustryTheme.colors
    val pinnable = LocalPinnableContainer.current
    val widthPx = with(LocalDensity.current) { 160.dp.roundToPx() }
    val bitmap by produceState<Bitmap?>(null, page.source, page.pageIndex, page.isBlank) {
        value = if (page.isBlank) null else runCatching { preview(page, widthPx) }.getOrNull()
    }
    val fade by animateFloatAsState(if (bitmap != null) 1f else 0f, tween(220), label = "fade")
    // Turns animate the short way round: 270 → 0 is a quarter forward, not
    // three quarters back, so the target angle accumulates instead of wrapping.
    var target by remember(page.id) { mutableFloatStateOf(page.quarterTurns * 90f) }
    var shown by remember(page.id) { mutableIntStateOf(page.quarterTurns) }
    if (page.quarterTurns != shown) {
        val delta = Math.floorMod(page.quarterTurns - shown, 4).let { if (it == 3) -1 else it }
        target += delta * 90f
        shown = page.quarterTurns
    }
    val turn by animateFloatAsState(target, tween(220), label = "turn")
    val sourceName = sources.getOrNull(page.source)?.name?.removeSuffix(".pdf")

    Column(modifier = modifier.alpha(if (dragging) 0.35f else 1f)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .background(if (dropTarget) colors.accent100 else colors.surface)
                .then(
                    when {
                        dropTarget -> Modifier.border(2.dp, colors.accent, RectangleShape)
                        selected -> Modifier.border(2.dp, colors.accent, RectangleShape)
                        else -> Modifier.blueprint(colors.divider, corners = false)
                    }
                )
                .pointerInput(page.id) {
                    var pin: PinnableContainer.PinnedHandle? = null
                    detectDragGesturesAfterLongPress(
                        onDragStart = { local ->
                            pin = pinnable?.pin()
                            drag.start(page.id, local)
                        },
                        onDrag = { change, amount ->
                            change.consume()
                            drag.move(amount)
                        },
                        onDragEnd = { drag.end(commit = true); pin?.release(); pin = null },
                        onDragCancel = { drag.end(commit = false); pin?.release(); pin = null },
                    )
                }
                .clickable(onClick = onClick)
                .padding(8.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (page.isBlank) {
                val size = OrganiseEdits.shownSize(page, sources) ?: OrganiseEdits.A4
                Box(
                    modifier = Modifier
                        .aspectRatio(size.widthPt / size.heightPt)
                        .background(androidx.compose.ui.graphics.Color.White)
                        .border(1.dp, colors.divider, RectangleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.organise_blank).uppercase(),
                        style = IndustryTheme.type.label,
                        color = colors.neutral400,
                    )
                }
            } else {
                bitmap?.let {
                    // Square tile, fitted image: a page turned a quarter still fits.
                    Image(
                        bitmap = it.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(fade)
                            .graphicsLayer { rotationZ = turn },
                    )
                }
            }
            if (selected) {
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
        Spacer(Modifier.height(4.dp))
        // The ordering guide — drawn here and never written into the PDF.
        Text(
            text = if (page.source > 0 && sourceName != null) "$number · $sourceName" else "$number",
            style = IndustryTheme.type.caption,
            color = if (selected) colors.accent else colors.neutral700,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AddTile(onClick: () -> Unit) {
    val colors = IndustryTheme.colors
    Column {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .blueprint(colors.neutral400, corners = false)
                .clickable(onClick = onClick),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PmIcon(PmIcons.Plus, tint = colors.accent700, size = 20.dp)
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.organise_add_pages).uppercase(),
                style = IndustryTheme.type.label,
                color = colors.accent700,
            )
        }
    }
}

private class Choice(val icon: ImageVector, val title: String, val body: String, val onClick: () -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChoiceSheet(title: String, choices: List<Choice>, onDismiss: () -> Unit) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RectangleShape,
        containerColor = colors.bg,
    ) {
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(horizontal = space.screen)
                .padding(bottom = space.s6),
        ) {
            SectionLabel(text = title)
            Spacer(Modifier.height(space.s3))
            Hairline()
            choices.forEach { choice ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onDismiss()
                            choice.onClick()
                        }
                        .padding(vertical = space.s4),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(space.s4),
                ) {
                    PmIcon(choice.icon, tint = colors.accent700, size = 22.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = choice.title, style = IndustryTheme.type.row, color = colors.text)
                        Text(text = choice.body, style = IndustryTheme.type.caption, color = colors.neutral700)
                    }
                }
                Hairline()
            }
        }
    }
}
