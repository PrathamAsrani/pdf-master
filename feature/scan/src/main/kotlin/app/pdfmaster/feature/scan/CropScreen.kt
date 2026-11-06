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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.positionChange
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
import androidx.compose.ui.graphics.drawscope.clipPath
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
import kotlin.math.hypot
import kotlinx.coroutines.launch

/** Big enough to see an edge clearly, small enough to leave the photo visible. */
private val LOUPE_SIZE = 128.dp
private val LOUPE_MARGIN = 8.dp
private const val LOUPE_ZOOM = 2.5f

/**
 * 16 Adjust corners.
 *
 * Four independent handles, clamped to the image box, with the quad drawn live
 * between them. Manual by design: an auto-detect that gets it wrong costs more
 * than dragging four corners that were never wrong in the first place.
 *
 * The four sides are draggable too: a finger that lands on a line and not on a
 * handle slides that whole side in towards the middle or back out towards the
 * frame, which is the quick way to trim one margin without lining up two corners
 * by hand. Corners win any tie, so the exact gesture that worked before still
 * works — an edge is only picked up where no handle is under the finger.
 */
@Composable
internal fun CropScreen(
    page: ScanPage,
    loadImage: suspend (ScanPage, Int) -> Bitmap?,
    onApply: (CropQuad) -> Unit,
    onRotate: () -> Unit,
    onCancel: () -> Unit,
    detectEdges: suspend (ScanPage) -> CropQuad?,
) {
    // The page arrives with its detected corners when a page was found; with
    // none found, the editor starts on a slight inset — the whole frame would
    // put the handles on the screen edge where they are hard to grab.
    var quad by remember(page.id, page.quad) { mutableStateOf(if (page.quad.isFull) CropQuad.INSET else page.quad) }
    var detecting by remember { mutableStateOf(false) }
    var noPageFound by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var activeHandle by remember { mutableStateOf(-1) }
    var activeEdge by remember { mutableStateOf(-1) }

    val targetPx = with(LocalDensity.current) { 900.dp.roundToPx() }
    val bitmap by produceState<Bitmap?>(initialValue = null, page.imagePath, page.rotationDegrees) {
        value = loadImage(page, targetPx)
    }

    val handleSizeDp = 30.dp
    val handlePx = with(LocalDensity.current) { handleSizeDp.toPx() }

    // A line is one hairline wide and impossible to hit at that width, so the
    // grab band around it is a touch target, not the stroke.
    val edgeReachPx = with(LocalDensity.current) { 22.dp.toPx() }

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
                .clipToBounds()
                .padding(horizontal = IndustryTheme.space.s6, vertical = IndustryTheme.space.s4),
            contentAlignment = Alignment.Center,
        ) {
            // The handle box is the image box: it takes the photo's exact aspect
            // ratio so a corner at 0.5,0.5 sits on the middle of the photo and
            // not on the middle of some letterboxed container.
            val aspect = bitmap?.let { it.width.toFloat() / it.height.toFloat() } ?: 0.707f
            Box(
                modifier = Modifier
                    .aspectRatio(aspect)
                    .onSizeChanged { boxSize = it }
                    .pointerInput(page.id, boxSize) {
                        // One loop rather than a drag detector: a drag detector
                        // only reports once the finger has moved, and the
                        // magnifier has to appear the moment a handle is
                        // touched — before the finger moves is exactly when
                        // someone is looking for where the edge is.
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            activeHandle = nearestHandle(quad, down.position, boxSize, handlePx)
                            activeEdge = if (activeHandle >= 0) -1 else nearestEdge(quad, down.position, boxSize, edgeReachPx)
                            if (activeHandle < 0 && activeEdge < 0) return@awaitEachGesture
                            down.consume()
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                val amount = change.positionChange()
                                change.consume()
                                if (amount == Offset.Zero || boxSize.width <= 0 || boxSize.height <= 0) continue
                                val dx = amount.x / boxSize.width
                                val dy = amount.y / boxSize.height
                                if (activeHandle >= 0) {
                                    val current = quad.points[activeHandle]
                                    quad = quad.withPoint(activeHandle, QuadPoint(current.x + dx, current.y + dy))
                                } else if (activeEdge >= 0) {
                                    quad = quad.withEdgeMoved(
                                        edge = activeEdge,
                                        dx = dx,
                                        dy = dy,
                                        aspect = boxSize.width.toFloat() / boxSize.height.toFloat(),
                                    )
                                }
                            }
                            activeHandle = -1
                            activeEdge = -1
                        }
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
                            // Side by side rather than one closed stroke, so the
                            // side being dragged can thicken on its own.
                            points.forEachIndexed { index, start ->
                                val end = points[(index + 1) % points.size]
                                val held = index == activeEdge
                                drawLine(
                                    color = DarkField.interactive,
                                    start = start,
                                    end = end,
                                    strokeWidth = if (held) 3.dp.toPx() else 1.5.dp.toPx(),
                                )
                            }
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

                // The magnifier, while a corner is held.
                val held = activeHandle
                if (image != null && held >= 0 && boxSize.width > 0) {
                    CropLoupe(
                        image = image,
                        quad = quad,
                        corner = held,
                        boxSize = boxSize,
                        modifier = Modifier.align(
                            if (LoupeMath.onRight(quad.points[held].x)) Alignment.TopEnd else Alignment.TopStart,
                        ),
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
                text = stringResource(
                    when {
                        noPageFound -> R.string.crop_no_page
                        page.quad.isFull -> R.string.crop_hint_manual
                        else -> R.string.crop_hint
                    },
                ),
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
                        text = stringResource(if (detecting) R.string.crop_detecting else R.string.crop_auto),
                        enabled = !detecting,
                        onClick = {
                            detecting = true
                            scope.launch {
                                val found = detectEdges(page)
                                detecting = false
                                noPageFound = found == null
                                quad = found ?: CropQuad.INSET
                            }
                        },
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

/**
 * A corner handle: a ring with a dot at the exact corner. Round, so its centre
 * — the point that becomes the page corner — is obvious from every side; a
 * square's centre is easy to misjudge at an angle.
 */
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
            .drawBehind {
                val radius = this.size.minDimension / 2f
                drawCircle(color = DarkField.interactive.copy(alpha = if (active) 0.32f else 0.18f), radius = radius)
                drawCircle(
                    color = DarkField.interactive,
                    radius = radius - 1.dp.toPx(),
                    style = Stroke(width = if (active) 2.5.dp.toPx() else 1.5.dp.toPx()),
                )
                drawCircle(color = DarkField.interactive, radius = if (active) 4.dp.toPx() else 3.dp.toPx())
            },
    )
}

/**
 * The photo around the held corner, magnified, in a round window placed away
 * from the finger. The corner is always at the crosshair; the crop lines are
 * drawn through it too, so the edge can be laid along the document's edge
 * rather than just its corner dropped on a point.
 */
@Composable
private fun CropLoupe(
    image: Bitmap,
    quad: CropQuad,
    corner: Int,
    boxSize: IntSize,
    modifier: Modifier = Modifier,
) {
    val picture = remember(image) { image.asImageBitmap() }
    Box(
        modifier = modifier
            .padding(LOUPE_MARGIN)
            .size(LOUPE_SIZE)
            .drawBehind {
                val radius = size.minDimension / 2f
                val centre = Offset(size.width / 2f, size.height / 2f)
                val circle = Path().apply { addOval(androidx.compose.ui.geometry.Rect(centre, radius)) }
                val point = quad.points[corner]
                val pxPerScreen = image.width.toFloat() / boxSize.width
                val halfSpan = LoupeMath.halfSpan(radius, LOUPE_ZOOM, pxPerScreen)
                val window = LoupeMath.window(point.x * image.width, point.y * image.height, halfSpan, image.width, image.height)
                clipPath(circle) {
                    drawRect(DarkField.fieldDeep)
                    if (!window.isEmpty) {
                        drawImage(
                            image = picture,
                            srcOffset = androidx.compose.ui.unit.IntOffset(window.srcLeft, window.srcTop),
                            srcSize = IntSize(window.srcWidth, window.srcHeight),
                            dstOffset = androidx.compose.ui.unit.IntOffset((window.dstLeft * size.width).toInt(), (window.dstTop * size.height).toInt()),
                            dstSize = IntSize(
                                ((window.dstRight - window.dstLeft) * size.width).toInt(),
                                ((window.dstBottom - window.dstTop) * size.height).toInt(),
                            ),
                        )
                    }
                    // The crop lines, at the same magnification about the corner.
                    val zoom = LOUPE_ZOOM
                    val at = Offset(point.x * boxSize.width, point.y * boxSize.height)
                    fun map(p: QuadPoint) = centre + (Offset(p.x * boxSize.width, p.y * boxSize.height) - at) * zoom
                    val pts = quad.points.map(::map)
                    pts.forEachIndexed { i, start ->
                        drawLine(DarkField.interactive, start, pts[(i + 1) % pts.size], strokeWidth = 1.5.dp.toPx())
                    }
                    // Crosshair: the exact point that becomes the corner. Dark
                    // under light, so it shows on white paper and on a dark desk
                    // alike — a document corner is usually both at once.
                    val arm = 12.dp.toPx()
                    val gap = 3.dp.toPx()
                    for ((ink, width) in listOf(DarkField.fieldDeep to 3.5.dp.toPx(), DarkField.onField to 1.5.dp.toPx())) {
                        drawLine(ink, centre - Offset(arm, 0f), centre - Offset(gap, 0f), width)
                        drawLine(ink, centre + Offset(gap, 0f), centre + Offset(arm, 0f), width)
                        drawLine(ink, centre - Offset(0f, arm), centre - Offset(0f, gap), width)
                        drawLine(ink, centre + Offset(0f, gap), centre + Offset(0f, arm), width)
                    }
                }
                drawCircle(DarkField.fieldDeep, radius - 1.dp.toPx(), centre, style = Stroke(3.5.dp.toPx()))
                drawCircle(DarkField.onField, radius - 1.dp.toPx(), centre, style = Stroke(1.5.dp.toPx()))
            },
    )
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

/**
 * Picks the side under the finger, if it landed on one.
 *
 * Distance is measured in pixels on the screen, not in normalised units, so the
 * grab band is the same width on every side of a photo of any shape. Only the
 * segment counts: past either end of a line the nearest corner is what the
 * finger is really reaching for, and that is [nearestHandle]'s job.
 */
private fun nearestEdge(
    quad: CropQuad,
    position: Offset,
    boxSize: IntSize,
    reachPx: Float,
): Int {
    if (boxSize.width == 0 || boxSize.height == 0) return -1
    val points = quad.points.map { Offset(it.x * boxSize.width, it.y * boxSize.height) }
    var best = -1
    var bestDistance = reachPx
    points.forEachIndexed { index, start ->
        val end = points[(index + 1) % points.size]
        val distance = distanceToSegment(position, start, end)
        if (distance <= bestDistance) {
            best = index
            bestDistance = distance
        }
    }
    return best
}

/** Shortest distance from a point to a line segment — zero past neither end. */
private fun distanceToSegment(point: Offset, start: Offset, end: Offset): Float {
    val ex = end.x - start.x
    val ey = end.y - start.y
    val lengthSquared = ex * ex + ey * ey
    if (lengthSquared < 1e-4f) return hypot(point.x - start.x, point.y - start.y)
    val t = (((point.x - start.x) * ex + (point.y - start.y) * ey) / lengthSquared)
        .coerceIn(0f, 1f)
    return hypot(point.x - (start.x + t * ex), point.y - (start.y + t * ey))
}
