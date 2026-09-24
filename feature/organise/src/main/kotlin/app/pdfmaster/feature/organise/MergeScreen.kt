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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.data.MergePage
import app.pdfmaster.core.data.MergeSource
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcon
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.ScreenHeader
import app.pdfmaster.core.design.SectionLabel
import app.pdfmaster.core.design.blueprint

/**
 * 24 Merge. Two steps on one screen: which documents, then which pages.
 *
 * Splitting it this way is the point of the feature. Anyone can concatenate
 * files; what people actually want is the third page of one thing in front of
 * the second page of another, and that needs the documents settled first and
 * the pages settled second.
 *
 * Nothing here edits a page. Merging is about arrangement, and mixing the two
 * would mean answering what an edit to a page means when the page is dropped.
 */
@Composable
internal fun MergeScreen(
    state: MergeUiState,
    onAddDocuments: () -> Unit,
    onAddImages: () -> Unit,
    onMoveDocument: (Int, Int) -> Unit,
    onRemoveDocument: (Int) -> Unit,
    onContinue: () -> Unit,
    onBackToDocuments: () -> Unit,
    onSelectPage: (String?) -> Unit,
    onMovePage: (Int) -> Unit,
    onRemovePage: () -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
    preview: suspend (MergePage, Int) -> android.graphics.Bitmap?,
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
                title = stringResource(
                    if (state.step == MergeStep.DOCUMENTS) R.string.merge_title else R.string.merge_pages_title
                ),
                subtitle = when (state.step) {
                    MergeStep.DOCUMENTS -> stringResource(R.string.merge_documents_sub)
                    MergeStep.PAGES -> stringResource(R.string.merge_pages_sub, state.pages.size)
                },
                leading = {
                    GhostButton(
                        text = stringResource(R.string.back),
                        onClick = if (state.step == MergeStep.PAGES) onBackToDocuments else onBack,
                        leading = PmIcons.ArrowLeft,
                    )
                },
            )
        }

        Box(modifier = Modifier.weight(1f)) {
            when (state.step) {
                MergeStep.DOCUMENTS -> DocumentList(
                    sources = state.sources,
                    onMove = onMoveDocument,
                    onRemove = onRemoveDocument,
                    onAddDocuments = onAddDocuments,
                    onAddImages = onAddImages,
                    isFull = state.isFull,
                )
                MergeStep.PAGES -> PageGrid(
                    pages = state.pages,
                    sources = state.sources,
                    selectedId = state.selectedPageId,
                    onSelect = onSelectPage,
                    preview = preview,
                )
            }
        }

        Column(modifier = Modifier.navigationBarsPadding()) {
            Hairline()
            // The page controls sit beside the primary action rather than on
            // each tile: a row of buttons on every thumbnail leaves no room for
            // the thumbnail.
            if (state.step == MergeStep.PAGES && state.selectedPageId != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = space.screen, vertical = space.s2),
                    horizontalArrangement = Arrangement.spacedBy(space.s2),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GhostButton(
                        text = stringResource(R.string.merge_move_back),
                        onClick = { onMovePage(-1) },
                        leading = PmIcons.ChevronLeft,
                    )
                    GhostButton(
                        text = stringResource(R.string.merge_move_on),
                        onClick = { onMovePage(1) },
                        leading = PmIcons.ChevronRight,
                    )
                    Spacer(Modifier.weight(1f))
                    GhostButton(
                        text = stringResource(R.string.merge_remove_page),
                        onClick = onRemovePage,
                        leading = PmIcons.Trash,
                    )
                }
            }
            Box(modifier = Modifier.padding(space.screen)) {
                when (state.step) {
                    MergeStep.DOCUMENTS -> PrimaryButton(
                        text = stringResource(R.string.merge_arrange_pages),
                        onClick = onContinue,
                        enabled = state.canContinue,
                    )
                    MergeStep.PAGES -> PrimaryButton(
                        text = stringResource(R.string.merge_save, state.pages.size),
                        onClick = onSave,
                        enabled = state.canSave,
                    )
                }
            }
        }
    }
}

@Composable
private fun DocumentList(
    sources: List<MergeSource>,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
    onAddDocuments: () -> Unit,
    onAddImages: () -> Unit,
    isFull: Boolean,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = space.screen,
            end = space.screen,
            top = space.s4,
            bottom = space.s8,
        ),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(space.s3)) {
                GhostButton(
                    text = stringResource(R.string.merge_add_pdfs),
                    onClick = onAddDocuments,
                    leading = PmIcons.Plus,
                    enabled = !isFull,
                )
                GhostButton(
                    text = stringResource(R.string.merge_add_pictures),
                    onClick = onAddImages,
                    leading = PmIcons.Image,
                    enabled = !isFull,
                )
            }
            Spacer(Modifier.height(space.s6))
            if (sources.isNotEmpty()) {
                SectionLabel(text = stringResource(R.string.merge_in_this_order))
                Spacer(Modifier.height(space.s3))
                Hairline()
            }
        }

        if (sources.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.merge_empty),
                    style = IndustryTheme.type.bodySmall,
                    color = colors.neutral700,
                    modifier = Modifier.padding(vertical = space.s6),
                )
            }
        } else {
            itemsIndexed(sources) { index, source ->
                DocumentRow(
                    position = index + 1,
                    source = source,
                    canMoveUp = index > 0,
                    canMoveDown = index < sources.size - 1,
                    onUp = { onMove(index, index - 1) },
                    onDown = { onMove(index, index + 1) },
                    onRemove = { onRemove(index) },
                )
            }
        }
    }
}

@Composable
private fun DocumentRow(
    position: Int,
    source: MergeSource,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = space.s3),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(space.s3),
        ) {
            Text(
                text = "%02d".format(position),
                style = IndustryTheme.type.label,
                color = colors.accent700,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = source.name.removeSuffix(".pdf"),
                    style = IndustryTheme.type.row,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = pluralStringResource(
                        R.plurals.page_count,
                        source.pageCount,
                        source.pageCount,
                    ),
                    style = IndustryTheme.type.caption,
                    color = colors.neutral700,
                )
            }
            IconStep(PmIcons.ChevronLeft, rotate = 90f, enabled = canMoveUp, onClick = onUp)
            IconStep(PmIcons.ChevronRight, rotate = 90f, enabled = canMoveDown, onClick = onDown)
            IconStep(PmIcons.X, enabled = true, onClick = onRemove)
        }
        Hairline()
    }
}

@Composable
private fun IconStep(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
    rotate: Float = 0f,
) {
    val colors = IndustryTheme.colors
    Box(
        modifier = Modifier
            .size(IndustryTheme.space.touch)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        PmIcon(
            icon,
            tint = if (enabled) colors.accent700 else colors.neutral400,
            size = 18.dp,
            modifier = if (rotate == 0f) Modifier else Modifier.rotate(rotate),
        )
    }
}

@Composable
private fun PageGrid(
    pages: List<MergePage>,
    sources: List<MergeSource>,
    selectedId: String?,
    onSelect: (String?) -> Unit,
    preview: suspend (MergePage, Int) -> android.graphics.Bitmap?,
) {
    val space = IndustryTheme.space
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 96.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(space.screen),
        horizontalArrangement = Arrangement.spacedBy(space.s3),
        verticalArrangement = Arrangement.spacedBy(space.s3),
    ) {
        items(pages, key = { it.id }) { page ->
            PageTile(
                page = page,
                position = pages.indexOf(page) + 1,
                sourceName = sources.getOrNull(page.source)?.name.orEmpty(),
                selected = page.id == selectedId,
                onClick = { onSelect(page.id) },
                preview = preview,
            )
        }
    }
}

@Composable
private fun PageTile(
    page: MergePage,
    position: Int,
    sourceName: String,
    selected: Boolean,
    onClick: () -> Unit,
    preview: suspend (MergePage, Int) -> android.graphics.Bitmap?,
) {
    val colors = IndustryTheme.colors
    val density = LocalDensity.current
    val widthPx = with(density) { 96.dp.roundToPx() }

    val bitmap by produceState<android.graphics.Bitmap?>(null, page.id) {
        value = runCatching { preview(page, widthPx) }.getOrNull()
    }
    val fade by animateFloatAsState(
        targetValue = if (bitmap != null) 1f else 0f,
        animationSpec = tween(220),
        label = "pageFade",
    )
    val border by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(160),
        label = "pageBorder",
    )

    Column(modifier = Modifier.clickable(onClick = onClick)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.72f)
                .background(colors.surface)
                .blueprint(
                    if (border > 0.5f) colors.accent else colors.divider,
                    corners = false,
                    borderWidth = if (border > 0.5f) 2.dp else 1.dp,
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
        }
        Spacer(Modifier.height(3.dp))
        // The position in the merged document, and where the page came from —
        // without the source, twenty similar pages are impossible to tell apart.
        Text(
            text = "$position · ${sourceName.removeSuffix(".pdf")}",
            style = IndustryTheme.type.caption,
            color = if (selected) colors.accent else colors.neutral700,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
