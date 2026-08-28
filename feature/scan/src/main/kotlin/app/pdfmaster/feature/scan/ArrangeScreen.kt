package app.pdfmaster.feature.scan

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcon
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.ScreenHeader
import app.pdfmaster.core.design.blueprint
import app.pdfmaster.core.design.stripes
import app.pdfmaster.core.model.ScanPage

private const val COLUMNS = 3

/**
 * 14 Arrange pages, and 15 the reorder in progress.
 *
 * The hub of the flow: every page can be reordered by dragging, opened for
 * cropping by tapping, or removed outright, and more pages can join at any time.
 *
 * The numbers under the tiles are ordering guides for the person arranging them.
 * They are drawn here and nowhere else — the exporter never sees them.
 */
@Composable
internal fun ArrangeScreen(
    pages: List<ScanPage>,
    loadThumbnail: suspend (ScanPage, Int) -> Bitmap?,
    onMove: (Int, Int) -> Unit,
    onRemove: (Long) -> Unit,
    onCrop: (Long) -> Unit,
    onAddMore: () -> Unit,
    onCreate: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space

    // Tile bounds in root coordinates, so a drag can hit-test what is under the finger.
    val tileBounds = remember { mutableStateMapOf<Int, Rect>() }
    var containerOrigin by remember { mutableStateOf(Offset.Zero) }
    var dragIndex by remember { mutableStateOf(-1) }
    var dropIndex by remember { mutableStateOf(-1) }
    var dragPosition by remember { mutableStateOf(Offset.Zero) }

    fun indexAt(local: Offset): Int {
        val root = local + containerOrigin
        return tileBounds.entries.firstOrNull { it.value.contains(root) }?.key ?: -1
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding(),
    ) {
        ScreenHeader(
            title = stringResource(R.string.arrange_title),
            subtitle = stringResource(R.string.arrange_sub),
            leading = {
                GhostButton(text = stringResource(R.string.back), onClick = onBack, leading = PmIcons.ArrowLeft)
            },
            trailing = {
                Text(
                    text = stringResource(R.string.arrange_count, pages.size),
                    style = IndustryTheme.type.label,
                    color = colors.neutral700,
                )
            },
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(space.screen)
                .onGloballyPositioned { containerOrigin = it.positionInRoot() }
                .pointerInput(pages.size) {
                    detectTapGestures { offset ->
                        // A tap that never moved opens the crop editor rather
                        // than reordering — the two gestures must not collide.
                        val index = indexAt(offset)
                        if (index in pages.indices) onCrop(pages[index].id)
                    }
                }
                .pointerInput(pages.size) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            dragIndex = indexAt(offset)
                            dropIndex = dragIndex
                            dragPosition = offset
                        },
                        onDrag = { change, amount ->
                            change.consume()
                            dragPosition += amount
                            if (dragIndex >= 0) {
                                val target = indexAt(dragPosition)
                                if (target in pages.indices) dropIndex = target
                            }
                        },
                        onDragEnd = {
                            if (dragIndex >= 0 && dropIndex >= 0 && dragIndex != dropIndex) {
                                onMove(dragIndex, dropIndex)
                            }
                            dragIndex = -1
                            dropIndex = -1
                        },
                        onDragCancel = {
                            // The page goes back where it came from. Never lost.
                            dragIndex = -1
                            dropIndex = -1
                        },
                    )
                },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(space.s3)) {
                val cells = pages.size + 1 // the trailing ADD MORE tile
                val rows = (cells + COLUMNS - 1) / COLUMNS
                repeat(rows) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(space.s3)) {
                        repeat(COLUMNS) { column ->
                            val index = row * COLUMNS + column
                            when {
                                index < pages.size -> {
                                    val page = pages[index]
                                    PageTile(
                                        page = page,
                                        number = index + 1,
                                        loadThumbnail = loadThumbnail,
                                        isDragging = index == dragIndex,
                                        isDropTarget = index == dropIndex && dragIndex >= 0 && dragIndex != dropIndex,
                                        onRemove = { onRemove(page.id) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .onGloballyPositioned { coords ->
                                                tileBounds[index] = Rect(
                                                    coords.positionInRoot(),
                                                    androidx.compose.ui.geometry.Size(
                                                        coords.size.width.toFloat(),
                                                        coords.size.height.toFloat(),
                                                    ),
                                                )
                                            },
                                    )
                                }

                                index == pages.size -> AddMoreTile(
                                    onClick = onAddMore,
                                    modifier = Modifier.weight(1f),
                                )

                                else -> Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                if (pages.isEmpty()) {
                    Text(
                        text = stringResource(R.string.arrange_empty),
                        style = IndustryTheme.type.bodySmall,
                        color = colors.neutral700,
                        modifier = Modifier.padding(top = space.s4),
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = space.screen)
                .padding(bottom = space.s6),
        ) {
            Text(
                text = stringResource(R.string.arrange_note),
                style = IndustryTheme.type.caption,
                color = colors.neutral700,
            )
            Spacer(Modifier.height(space.s3))
            PrimaryButton(
                text = stringResource(R.string.arrange_create),
                onClick = onCreate,
                enabled = pages.isNotEmpty(),
            )
        }
    }
}

@Composable
private fun PageTile(
    page: ScanPage,
    number: Int,
    loadThumbnail: suspend (ScanPage, Int) -> Bitmap?,
    isDragging: Boolean,
    isDropTarget: Boolean,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = IndustryTheme.colors
    val thumbPx = with(LocalDensity.current) { 220.dp.roundToPx() }
    val thumbnail by produceState<Bitmap?>(
        initialValue = null,
        page.id,
        page.quad,
        page.rotationDegrees,
    ) {
        value = loadThumbnail(page, thumbPx)
    }

    Box(
        modifier = modifier
            .aspectRatio(1f / 1.32f)
            .alpha(if (isDragging) 0.35f else 1f)
            .rotate(if (isDragging) -1.5f else 0f)
            .background(if (isDropTarget) colors.accent100 else colors.bg)
            .then(
                if (isDropTarget) {
                    Modifier.dashedBorder(colors.accent, 2.dp)
                } else {
                    Modifier.blueprint(colors.divider, cornerColor = colors.ink(0.45f))
                }
            ),
    ) {
        val bitmap = thumbnail
        if (bitmap == null) {
            Box(modifier = Modifier.fillMaxSize().stripes(colors.accent200))
        } else {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // The ordering guide. It lives in this overlay and nowhere else.
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(colors.bg.copy(alpha = 0.92f))
                .padding(vertical = 3.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.arrange_page, number).uppercase(),
                style = IndustryTheme.type.label,
                color = colors.neutral800,
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(22.dp)
                .background(colors.neutral900)
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            PmIcon(
                PmIcons.X,
                contentDescription = stringResource(R.string.arrange_remove, number),
                tint = colors.bg,
                size = 13.dp,
            )
        }
    }
}

@Composable
private fun AddMoreTile(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = IndustryTheme.colors
    Column(
        modifier = modifier
            .aspectRatio(1f / 1.32f)
            .dashedBorder(colors.neutral400, 1.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PmIcon(PmIcons.Plus, tint = colors.accent700, size = 20.dp)
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.arrange_add_more).uppercase(),
            style = IndustryTheme.type.label,
            color = colors.accent700,
        )
    }
}

/** The dashed outline used for the drop target and the ADD MORE tile. */
private fun Modifier.dashedBorder(
    color: androidx.compose.ui.graphics.Color,
    width: androidx.compose.ui.unit.Dp,
): Modifier = drawBehind {
    val stroke = width.toPx()
    drawRect(
        color = color,
        topLeft = Offset(stroke / 2f, stroke / 2f),
        size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
        style = Stroke(
            width = stroke,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f), 0f),
        ),
    )
}
