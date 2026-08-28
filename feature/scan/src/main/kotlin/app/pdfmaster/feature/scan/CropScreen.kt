package app.pdfmaster.feature.scan

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.design.BlueprintSpinner
import app.pdfmaster.core.design.DarkField
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.SecondaryButton
import app.pdfmaster.core.model.CropQuad
import app.pdfmaster.core.model.QuadPoint
import app.pdfmaster.core.model.ScanPage
import kotlin.math.abs

/**
 * 16 Adjust corners.
 *
 * Four independent handles, clamped to the image box, with the quad drawn live
 * between them. Manual by design: an auto-detect that gets it wrong costs more
 * than dragging four corners that were never wrong in the first place.
 */
@Composable
internal fun CropScreen(
    page: ScanPage,
    loadImage: suspend (ScanPage, Int) -> Bitmap?,
    onApply: (CropQuad) -> Unit,
    onRotate: () -> Unit,
    onCancel: () -> Unit,
) {
    var quad by remember(page.id) { mutableStateOf(if (page.quad.isFull) CropQuad.INSET else page.quad) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var activeHandle by remember { mutableStateOf(-1) }

    val targetPx = with(LocalDensity.current) { 900.dp.roundToPx() }
    val bitmap by produceState<Bitmap?>(initialValue = null, page.imagePath, page.rotationDegrees) {
        value = loadImage(page, targetPx)
    }

    val handleSizeDp = 30.dp
    val handlePx = with(LocalDensity.current) { handleSizeDp.toPx() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkField.field)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = IndustryTheme.space.screen, vertical = IndustryTheme.space.s2),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GhostButton(
                text = stringResource(R.string.cancel),
                onClick = onCancel,
                color = DarkField.interactive,
            )
            Text(
                text = stringResource(R.string.crop_title).uppercase(),
                style = IndustryTheme.type.screenTitle,
                color = DarkField.onField,
                modifier = Modifier.weight(1f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            GhostButton(
                text = stringResource(R.string.crop_apply),
                onClick = { onApply(quad) },
                color = DarkField.onField,
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = IndustryTheme.space.s6, vertical = IndustryTheme.space.s4),
            contentAlignment = Alignment.Center,
        ) {
            // The handle box is the image box: it takes the photo's exact aspect
            // ratio so a corner at 0.5,0.5 sits on the middle of the photo and
            // not on the middle of some letterboxed container.
            val aspect = bitmap?.let { it.width.toFloat() / it.height.toFloat() } ?: 0.707f
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .aspectRatio(aspect)
                    .onSizeChanged { boxSize = it }
                    .pointerInput(page.id, boxSize) {
                        detectDragGestures(
                            onDragStart = { start ->
                                activeHandle = nearestHandle(quad, start, boxSize, handlePx)
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                if (activeHandle >= 0 && boxSize.width > 0 && boxSize.height > 0) {
                                    val current = quad.points[activeHandle]
                                    quad = quad.withPoint(
                                        activeHandle,
                                        QuadPoint(
                                            current.x + amount.x / boxSize.width,
                                            current.y + amount.y / boxSize.height,
                                        ),
                                    )
                                }
                            },
                            onDragEnd = { activeHandle = -1 },
                            onDragCancel = { activeHandle = -1 },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                val image = bitmap
                if (image == null) {
                    BlueprintSpinner(
                        trackColor = DarkField.line,
                        indicatorColor = DarkField.interactive,
                    )
                } else {
                    Image(
                        bitmap = image.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                // The quad, drawn over the image box the handles are clamped to.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind {
                            val points = quad.points.map {
                                Offset(it.x * size.width, it.y * size.height)
                            }
                            val path = Path().apply {
                                moveTo(points[0].x, points[0].y)
                                points.drop(1).forEach { lineTo(it.x, it.y) }
                                close()
                            }
                            drawPath(path, Color(0x385980A6))
                            drawPath(
                                path,
                                DarkField.interactive,
                                style = Stroke(width = 1.5.dp.toPx()),
                            )
                        },
                )

                quad.points.forEachIndexed { index, point ->
                    CropHandle(
                        point = point,
                        boxSize = boxSize,
                        size = handleSizeDp,
                        active = index == activeHandle,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = IndustryTheme.space.screen)
                .padding(bottom = IndustryTheme.space.s6),
        ) {
            Text(
                text = stringResource(R.string.crop_hint),
                style = IndustryTheme.type.caption,
                color = DarkField.muted,
            )
            Spacer(Modifier.height(IndustryTheme.space.s3))
            Row(horizontalArrangement = Arrangement.spacedBy(IndustryTheme.space.s3)) {
                Box(Modifier.weight(1f)) {
                    SecondaryButton(
                        text = stringResource(R.string.crop_reset),
                        onClick = { quad = CropQuad.FULL },
                        borderColor = DarkField.line,
                        contentColor = DarkField.interactive,
                    )
                }
                Box(Modifier.weight(1f)) {
                    SecondaryButton(
                        text = stringResource(R.string.crop_auto),
                        onClick = { quad = CropQuad.INSET },
                        borderColor = DarkField.line,
                        contentColor = DarkField.interactive,
                    )
                }
                Box(Modifier.weight(1f)) {
                    SecondaryButton(
                        text = stringResource(R.string.crop_rotate),
                        onClick = onRotate,
                        borderColor = DarkField.line,
                        contentColor = DarkField.interactive,
                    )
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.CropHandle(
    point: QuadPoint,
    boxSize: IntSize,
    size: androidx.compose.ui.unit.Dp,
    active: Boolean,
) {
    val density = LocalDensity.current
    val halfPx = with(density) { size.toPx() / 2f }
    val x = with(density) { (point.x * boxSize.width - halfPx).toDp() }
    val y = with(density) { (point.y * boxSize.height - halfPx).toDp() }

    Box(
        modifier = Modifier
            .align(Alignment.TopStart)
            // An offset, not padding: a handle sitting on the top-left corner of
            // the image has a negative position by design.
            .offset(x = x, y = y)
            .size(size)
            .background(DarkField.interactive.copy(alpha = 0.18f))
            .drawBehind {
                drawRect(
                    color = DarkField.interactive,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(if (active) 10.dp else 8.dp)
                .background(DarkField.interactive),
        )
    }
}

/** Picks the handle under the finger, if the finger landed near one. */
private fun nearestHandle(
    quad: CropQuad,
    position: Offset,
    boxSize: IntSize,
    handlePx: Float,
): Int {
    if (boxSize.width == 0 || boxSize.height == 0) return -1
    val reach = handlePx * 1.4f
    var best = -1
    var bestDistance = Float.MAX_VALUE
    quad.points.forEachIndexed { index, p ->
        val dx = abs(p.x * boxSize.width - position.x)
        val dy = abs(p.y * boxSize.height - position.y)
        val distance = dx + dy
        if (dx <= reach && dy <= reach && distance < bestDistance) {
            best = index
            bestDistance = distance
        }
    }
    return best
}
