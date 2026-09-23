package app.pdfmaster.feature.edit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.design.BlueprintSpinner
import app.pdfmaster.core.design.DarkField
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcon
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.blueprint
import app.pdfmaster.core.model.EditPoint
import app.pdfmaster.core.model.EditRect
import app.pdfmaster.core.model.EraseEdit
import app.pdfmaster.core.model.ImageEdit
import app.pdfmaster.core.model.InkEdit
import app.pdfmaster.core.model.PageEdit
import app.pdfmaster.core.model.RectCorner
import app.pdfmaster.core.model.cornerAt
import app.pdfmaster.core.model.ShapeEdit
import app.pdfmaster.core.model.ShapeKind
import app.pdfmaster.core.model.TextEdit
import app.pdfmaster.core.model.boundsContain

/**
 * Editing a page: the page underneath, the edits drawn on top of it, and a
 * toolbar that says what the next drag will mean.
 *
 * What is drawn here is a preview in the same units the file will be written
 * in — every edit is stored in PDF points, and the canvas only scales them — so
 * what someone sees is what lands in the document.
 */
@Composable
internal fun EditScreen(
    state: EditUiState,
    loadPage: suspend (Int, Int) -> android.graphics.Bitmap?,
    loadPicture: suspend (String) -> android.graphics.Bitmap?,
    onTool: (EditTool) -> Unit,
    onShape: (ShapeKind) -> Unit,
    onColor: (Int) -> Unit,
    onTap: (EditPoint) -> Unit,
    onDoubleTap: (EditPoint) -> Unit,
    onConfirmText: (String) -> Unit,
    onDismissText: () -> Unit,
    onDelete: () -> Unit,
    onMove: (Float, Float) -> Unit,
    onResize: (Float) -> Unit,
    onResizeBy: (RectCorner, Float, Float) -> Unit,
    onAddShape: (EditRect) -> Unit,
    onAddInk: (List<EditPoint>) -> Unit,
    onAddErase: (EditRect) -> Unit,
    onPickImage: (EditRect) -> Unit,
    onUndo: () -> Unit,
    onSave: () -> Unit,
    onPage: (Int) -> Unit,
    onBack: () -> Unit,
    onScreenCaptured: () -> Unit,
    onPay: () -> Unit,
    onDismissPaywall: () -> Unit,
) {
    if (state.loading) {
        Box(Modifier.fillMaxSize().background(DarkField.field), contentAlignment = Alignment.Center) {
            BlueprintSpinner(trackColor = DarkField.line, indicatorColor = DarkField.interactive)
        }
        return
    }
    if (state.failed) {
        Column(
            modifier = Modifier.fillMaxSize().background(DarkField.field).padding(IndustryTheme.space.screen),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.edit_unavailable), style = IndustryTheme.type.body, color = DarkField.onField)
            Spacer(Modifier.height(IndustryTheme.space.s6))
            GhostButton(stringResource(R.string.edit_close), onBack, color = DarkField.interactive)
        }
        return
    }

    // An unpaid result cannot be screenshotted, cast or recorded out of the app.
    ProtectScreen(enabled = !state.paidFor, onCaptured = onScreenCaptured)

    Column(Modifier.fillMaxSize().background(DarkField.field)) {
        TopBar(state = state, onUndo = onUndo, onDelete = onDelete, onSave = onSave, onBack = onBack)

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            PageCanvas(
                state = state,
                loadPage = loadPage,
                loadPicture = loadPicture,
                onTap = onTap,
                onDoubleTap = onDoubleTap,
                onAddShape = onAddShape,
                onAddInk = onAddInk,
                onAddErase = onAddErase,
                onPickImage = onPickImage,
                onMove = onMove,
                onResize = onResize,
                onResizeBy = onResizeBy,
            )
        }

        if (state.pageCount > 1) {
            PageStrip(page = state.page, pageCount = state.pageCount, onPage = onPage)
        }
        Toolbar(state = state, onTool = onTool, onShape = onShape, onColor = onColor)
    }

    state.paywall?.let { reason ->
        PaywallSheet(
            reason = reason,
            price = state.price,
            purchasing = state.purchasing,
            onPay = onPay,
            onDismiss = onDismissPaywall,
        )
    }

    state.textPrompt?.let { prompt ->
        TextEntryDialog(
            target = prompt.target,
            initial = prompt.initial,
            onConfirm = onConfirmText,
            onDismiss = onDismissText,
        )
    }
}

@Composable
private fun TopBar(
    state: EditUiState,
    onUndo: () -> Unit,
    onDelete: () -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(DarkField.field)
            .statusBarsPadding()
            .padding(horizontal = IndustryTheme.space.screen, vertical = IndustryTheme.space.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GhostButton(
            text = stringResource(R.string.edit_back),
            onClick = onBack,
            color = DarkField.interactive,
            leading = PmIcons.ArrowLeft,
        )
        Spacer(Modifier.width(IndustryTheme.space.s4))
        Text(
            text = (state.document?.name ?: "").removeSuffix(".pdf").uppercase(),
            style = IndustryTheme.type.screenTitle,
            color = DarkField.onField,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        AnimatedVisibility(visible = state.selectedId != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GhostButton(
                    text = stringResource(R.string.edit_delete),
                    onClick = onDelete,
                    color = DarkField.interactive,
                )
                Spacer(Modifier.width(IndustryTheme.space.s4))
            }
        }
        GhostButton(
            text = stringResource(R.string.edit_undo),
            onClick = onUndo,
            enabled = state.canUndo,
            color = DarkField.interactive,
        )
        Spacer(Modifier.width(IndustryTheme.space.s4))
        GhostButton(
            text = stringResource(if (state.saving) R.string.edit_saving else R.string.edit_save),
            onClick = onSave,
            enabled = state.canUndo && !state.saving,
            color = DarkField.onField,
        )
    }
}

/**
 * The page, the edits on it, and every gesture that changes them.
 *
 * One gesture loop rather than three detectors: a tap selects or starts
 * something, a second tap opens text for retyping, one finger drags — drawing,
 * sizing a shape, or moving whatever is selected — and two fingers resize the
 * selection. Separate detectors fought each other over the same touch, which is
 * how a single tap once produced two copies of the same text.
 *
 * Positions are converted to page points the moment they arrive, so this is the
 * only place that knows the screen exists.
 */
@Composable
private fun PageCanvas(
    state: EditUiState,
    loadPage: suspend (Int, Int) -> android.graphics.Bitmap?,
    loadPicture: suspend (String) -> android.graphics.Bitmap?,
    onTap: (EditPoint) -> Unit,
    onDoubleTap: (EditPoint) -> Unit,
    onAddShape: (EditRect) -> Unit,
    onAddInk: (List<EditPoint>) -> Unit,
    onAddErase: (EditRect) -> Unit,
    onPickImage: (EditRect) -> Unit,
    onMove: (Float, Float) -> Unit,
    onResize: (Float) -> Unit,
    onResizeBy: (RectCorner, Float, Float) -> Unit,
) {
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    // True while the finger that went down started on the corner handle.
    var heldCorner by remember { mutableStateOf<RectCorner?>(null) }
    // Zoom belongs to the page, not to an edit: two fingers resize whatever is
    // selected, and magnify the page when nothing is.
    var zoom by remember(state.page) { mutableFloatStateOf(1f) }
    var pan by remember(state.page) { mutableStateOf(Offset.Zero) }
    var bitmap by remember(state.page) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragNow by remember { mutableStateOf<Offset?>(null) }
    var stroke by remember { mutableStateOf<List<Offset>>(emptyList()) }

    LaunchedEffect(state.page, canvasSize.width) {
        if (canvasSize.width > 0) bitmap = loadPage(state.page, canvasSize.width)
    }

    // Every picture placed on this page, decoded for the preview.
    var pictures by remember { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    val picturePaths = state.editsOnPage.filterIsInstance<ImageEdit>().map { it.imagePath }.distinct()
    LaunchedEffect(picturePaths) {
        val loaded = pictures.toMutableMap()
        for (path in picturePaths) {
            if (path in loaded) continue
            loadPicture(path)?.let { loaded[path] = it.asImageBitmap() }
        }
        pictures = loaded
    }

    val ratio = if (state.pageHeightPt > 0f) state.pageWidthPt / state.pageHeightPt else 0.707f
    val scale = if (canvasSize.width > 0 && state.pageWidthPt > 0f) {
        canvasSize.width / state.pageWidthPt
    } else {
        1f
    }

    /**
     * A touch lands on the page, in points.
     *
     * No zoom arithmetic here on purpose: the magnification is a graphics
     * layer, and Compose already hands pointer positions back in the layer's
     * own coordinates. Undoing it a second time moves every tap.
     */
    fun Offset.toPage() = EditPoint(x / scale, y / scale)
    fun rectOf(a: Offset, b: Offset): EditRect {
        val first = a.toPage()
        val second = b.toPage()
        return EditRect(
            left = minOf(first.x, second.x),
            top = minOf(first.y, second.y),
            width = kotlin.math.abs(first.x - second.x),
            height = kotlin.math.abs(first.y - second.y),
        )
    }

    // Fitted, not cropped: a tall page sized to the width spills past the top
    // and bottom of the view, and what cannot be seen cannot be tapped.
    BoxWithConstraints(
        modifier = Modifier
            .padding(IndustryTheme.space.s4)
            .fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
    val fitted = if (maxWidth / maxHeight > ratio) {
        DpSize(maxHeight * ratio, maxHeight)
    } else {
        DpSize(maxWidth, maxWidth / ratio)
    }
    fun clampPan(candidate: Offset, atZoom: Float): Offset {
        val maxX = (canvasSize.width * (atZoom - 1f) / 2f).coerceAtLeast(0f)
        val maxY = (canvasSize.height * (atZoom - 1f) / 2f).coerceAtLeast(0f)
        return Offset(candidate.x.coerceIn(-maxX, maxX), candidate.y.coerceIn(-maxY, maxY))
    }

    Box(
        modifier = Modifier
            .size(fitted)
            .graphicsLayer {
                scaleX = zoom
                scaleY = zoom
                translationX = pan.x
                translationY = pan.y
            }
            .background(Color.White)
            .onSizeChanged { canvasSize = it }
            .pointerInput(state.tool, scale, state.selectedId) {
                val slop = viewConfiguration.touchSlop
                var lastTapAt = 0L
                var lastTapPoint = Offset.Zero

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var position = down.position
                    heldCorner = state.selected?.let { selected ->
                        gripAt(down.position, selected, scale, HANDLE_TOUCH_PX / zoom)
                    }
                    var moved = false
                    var pinching = false
                    dragStart = position
                    dragNow = position
                    stroke = listOf(position)

                    var event: PointerEvent
                    do {
                        event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }

                        if (pressed >= 2) {
                            pinching = true
                            moved = true
                            val pinch = event.calculateZoom()
                            if (state.selectedId != null) {
                                // Something is picked up: the fingers resize it.
                                if (pinch != 1f) onResize(pinch)
                            } else {
                                // Nothing picked up: the fingers move the page.
                                zoom = (zoom * pinch).coerceIn(1f, MAX_ZOOM)
                                pan = clampPan(pan + event.calculatePan(), zoom)
                            }
                            event.changes.forEach { if (it.pressed) it.consume() }
                            continue
                        }

                        val change = event.changes.firstOrNull { it.pressed } ?: continue
                        val movement = change.position - position
                        position = change.position
                        if (!moved && (kotlin.math.abs(position.x - down.position.x) > slop ||
                                kotlin.math.abs(position.y - down.position.y) > slop)
                        ) {
                            moved = true
                        }
                        if (moved && !pinching) {
                            dragNow = position
                            // What the finger covered on the page, which is
                            // less than it covered on screen when magnified.
                            val onPage = Offset(
                                movement.x / (scale * zoom),
                                movement.y / (scale * zoom),
                            )
                            when {
                                // Started on the corner grip: the finger sizes
                                // the selection instead of carrying it.
                                heldCorner != null -> onResizeBy(heldCorner!!, onPage.x, onPage.y)
                                // A selected edit follows the finger.
                                state.selectedId != null -> onMove(onPage.x, onPage.y)
                                state.tool == EditTool.DRAW -> stroke = stroke + position
                                else -> Unit
                            }
                            change.consume()
                        }
                    } while (event.changes.any { it.pressed })

                    val start = dragStart
                    val end = dragNow
                    if (moved && !pinching && state.selectedId == null && start != null && end != null) {
                        when (state.tool) {
                            EditTool.DRAW -> onAddInk(stroke.map { it.toPage() })
                            EditTool.SHAPE -> onAddShape(rectOf(start, end))
                            EditTool.ERASE -> onAddErase(rectOf(start, end))
                            EditTool.IMAGE -> onPickImage(rectOf(start, end))
                            EditTool.TEXT, EditTool.PICK_COLOUR -> onTap(start.toPage())
                        }
                    } else if (!moved) {
                        val now = System.currentTimeMillis()
                        val near = (position - lastTapPoint).getDistance() < slop * 4
                        if (now - lastTapAt < DOUBLE_TAP_MILLIS && near) {
                            onDoubleTap(position.toPage())
                            lastTapAt = 0L
                        } else {
                            if (state.tool == EditTool.IMAGE && state.selectedId == null &&
                                editUnderneath(state, position.toPage()) == null
                            ) {
                                val at = position.toPage()
                                onPickImage(EditRect(at.x, at.y, IMAGE_SIDE_PT, IMAGE_SIDE_PT))
                            } else {
                                onTap(position.toPage())
                            }
                            lastTapAt = now
                            lastTapPoint = position
                        }
                    }

                    dragStart = null
                    dragNow = null
                    stroke = emptyList()
                    heldCorner = null
                }
            },
    ) {
        bitmap?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // What each erase should be painted, so the preview tells the truth.
        //
        // The writer does not paint anything over an erased area: it drops the
        // drawing operations inside it, and whatever was *behind* them — the
        // tint of a table cell, a coloured band — is still there in the saved
        // file. Painting the preview white therefore showed a hole that the
        // document never has, and on a page of tinted panels every edit looked
        // like damage. So the colour comes off the page itself, sampled from
        // just outside the area being removed.
        val erases = state.editsOnPage.filterIsInstance<EraseEdit>()
        val eraseFills = remember(bitmap, erases, scale) {
            bitmap?.let { page ->
                erases.associate { it.id to page.backgroundBands(it.rect, scale) }
            }.orEmpty()
        }

        val measurer = rememberTextMeasurer()
        // The outline fades in when something is picked up and out when it is
        // let go. Deliberately not a repeating pulse: that redraws the page —
        // text measuring and all — on every frame for as long as anything is
        // selected, which on a slow phone is a stutter for no information.
        val selectionAlpha by animateFloatAsState(
            targetValue = if (state.selectedId != null) 1f else 0f,
            animationSpec = tween(durationMillis = 180),
            label = "selectionAlpha",
        )

        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            for (edit in state.editsOnPage) drawEdit(edit, scale, measurer, pictures, eraseFills)

            // The text on the page that a tap would change.
            if (state.tool == EditTool.TEXT || state.tool == EditTool.PICK_COLOUR) {
                for (run in state.runs) {
                    drawRect(
                        color = Color(0xFF5980A6).copy(alpha = 0.10f),
                        topLeft = Offset(run.rect.left * scale, run.rect.top * scale),
                        size = Size(run.rect.width * scale, run.rect.height * scale),
                    )
                }
            }

            if (selectionAlpha > 0.01f) state.selected?.let { selected ->
                selectionBox(selected)?.let { box ->
                    val topLeft = Offset(box.left * scale, box.top * scale)
                    val size = Size(box.width * scale, box.height * scale)
                    drawRect(
                        color = Color(0xFF2563EB).copy(alpha = selectionAlpha),
                        topLeft = topLeft,
                        size = size,
                        style = Stroke(width = 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))),
                    )
                    // A grip on every corner this edit lets go of, each big
                    // enough to find with a thumb.
                    for (corner in gripsOf(selected)) {
                        val at = box.cornerAt(corner)
                        val centre = Offset(at.x * scale, at.y * scale)
                        drawCircle(
                            color = Color(0xFF2563EB).copy(alpha = selectionAlpha),
                            radius = HANDLE_RADIUS_PX,
                            center = centre,
                        )
                        drawCircle(
                            color = Color.White.copy(alpha = selectionAlpha),
                            radius = HANDLE_RADIUS_PX / 2.4f,
                            center = centre,
                        )
                    }

                    // Corner marks: the same registration language as the rest of the app.
                    val arm = 14f
                    for (corner in listOf(
                        topLeft,
                        Offset(topLeft.x + size.width, topLeft.y),
                        Offset(topLeft.x, topLeft.y + size.height),
                        Offset(topLeft.x + size.width, topLeft.y + size.height),
                    )) {
                        val mark = Color(0xFF2563EB).copy(alpha = selectionAlpha)
                        drawLine(mark, Offset(corner.x - arm, corner.y), Offset(corner.x + arm, corner.y), 2f)
                        drawLine(mark, Offset(corner.x, corner.y - arm), Offset(corner.x, corner.y + arm), 2f)
                    }
                }
            }

            // What the finger is doing right now.
            val start = dragStart
            val end = dragNow
            val live = Color(state.colorArgb)
            if (state.tool == EditTool.DRAW && stroke.size > 1 && state.selectedId == null) {
                val path = Path().apply {
                    moveTo(stroke.first().x, stroke.first().y)
                    stroke.drop(1).forEach { lineTo(it.x, it.y) }
                }
                drawPath(path, live, style = Stroke(width = state.strokeWidthPt * scale))
            } else if (start != null && end != null && state.selectedId == null) {
                val topLeft = Offset(minOf(start.x, end.x), minOf(start.y, end.y))
                val size = Size(kotlin.math.abs(end.x - start.x), kotlin.math.abs(end.y - start.y))
                when (state.tool) {
                    EditTool.ERASE -> {
                        val page = EditRect(
                            topLeft.x / scale,
                            topLeft.y / scale,
                            size.width / scale,
                            size.height / scale,
                        )
                        drawBands(bitmap?.backgroundBands(page, scale).orEmpty(), topLeft, size)
                        drawRect(
                            Color(0xFF2563EB).copy(alpha = 0.7f),
                            topLeft,
                            size,
                            style = Stroke(width = 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))),
                        )
                    }
                    EditTool.SHAPE -> when (state.shape) {
                        ShapeKind.ELLIPSE -> drawOval(live, topLeft, size, style = Stroke(state.strokeWidthPt * scale))
                        ShapeKind.LINE, ShapeKind.ARROW ->
                            drawLine(live, start, end, strokeWidth = state.strokeWidthPt * scale)
                        ShapeKind.RECTANGLE -> drawRect(live, topLeft, size, style = Stroke(state.strokeWidthPt * scale))
                    }
                    else -> Unit
                }
            }
        }
    }
    }
}

/** Draws a stored edit at screen scale — the same geometry the writer will use. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawEdit(
    edit: PageEdit,
    scale: Float,
    measurer: TextMeasurer,
    pictures: Map<String, ImageBitmap>,
    eraseFills: Map<String, List<Color>>,
) {
    when (edit) {
        is InkEdit -> {
            if (edit.points.size < 2) return
            val path = Path().apply {
                moveTo(edit.points.first().x * scale, edit.points.first().y * scale)
                edit.points.drop(1).forEach { lineTo(it.x * scale, it.y * scale) }
            }
            drawPath(path, Color(edit.colorArgb), style = Stroke(width = edit.strokeWidthPt * scale))
        }
        is ShapeEdit -> {
            val topLeft = Offset(edit.rect.left * scale, edit.rect.top * scale)
            val size = Size(edit.rect.width * scale, edit.rect.height * scale)
            val color = Color(edit.strokeArgb)
            val stroke = Stroke(width = edit.strokeWidthPt * scale)
            when (edit.kind) {
                ShapeKind.RECTANGLE -> drawRect(color, topLeft, size, style = stroke)
                ShapeKind.ELLIPSE -> drawOval(color, topLeft, size, style = stroke)
                ShapeKind.LINE, ShapeKind.ARROW -> drawLine(
                    color,
                    Offset(edit.rect.left * scale, edit.rect.top * scale),
                    Offset(edit.rect.right * scale, edit.rect.bottom * scale),
                    strokeWidth = edit.strokeWidthPt * scale,
                )
            }
        }
        // Erasing shows the ground the words were printed on, because that
        // ground is exactly what the saved file keeps. See `eraseFills`.
        is EraseEdit -> drawBands(
            eraseFills[edit.id].orEmpty(),
            Offset(edit.rect.left * scale, edit.rect.top * scale),
            Size(edit.rect.width * scale, edit.rect.height * scale),
        )
        is ImageEdit -> {
            val picture = pictures[edit.imagePath]
            val topLeft = IntOffset((edit.rect.left * scale).toInt(), (edit.rect.top * scale).toInt())
            val size = IntSize((edit.rect.width * scale).toInt(), (edit.rect.height * scale).toInt())
            if (picture != null) {
                drawImage(picture, dstOffset = topLeft, dstSize = size)
            } else {
                drawRect(
                    Color(0x22000000),
                    Offset(topLeft.x.toFloat(), topLeft.y.toFloat()),
                    Size(size.width.toFloat(), size.height.toFloat()),
                )
            }
        }
        // The words themselves, at the size they will be written in, wrapped to
        // the same box the writer will wrap them to.
        //
        // Measured first and coloured at draw time, deliberately: colour does
        // not affect layout, so the measurer hands back a cached layout when
        // only the colour has changed — and that layout paints the old colour.
        // Picking a new colour then appeared to do nothing at all.
        is TextEdit -> {
            val layout = measurer.measure(
                text = edit.text,
                style = TextStyle(
                    fontSize = (edit.sizePt * scale).toSp(),
                    fontFamily = FontFamily.Serif,
                    lineHeight = (edit.sizePt * 1.2f * scale).toSp(),
                ),
                constraints = Constraints(
                    maxWidth = (edit.rect.width * scale).toInt().coerceAtLeast(1),
                    maxHeight = (edit.rect.height * scale).toInt().coerceAtLeast(1),
                ),
            )
            drawText(
                textLayoutResult = layout,
                color = Color(edit.colorArgb),
                topLeft = Offset(edit.rect.left * scale, edit.rect.top * scale),
            )
        }
    }
}

/**
 * Which corners of a selected edit can be taken hold of.
 *
 * A box someone drew — an erase, a shape — offers all four, so a rectangle put
 * down roughly is trimmed from whichever side is wrong. A picture offers all
 * four too and keeps its proportions. Text offers only the bottom right,
 * because its other three corners are decided by the type, not by the box.
 */
private fun gripsOf(edit: PageEdit): List<RectCorner> = when (edit) {
    is EraseEdit, is ShapeEdit, is ImageEdit -> RectCorner.entries
    is TextEdit -> listOf(RectCorner.BOTTOM_RIGHT)
    is InkEdit -> emptyList()
}

/** The grip under a finger, or null when the finger landed elsewhere. */
private fun gripAt(position: Offset, edit: PageEdit, scale: Float, within: Float): RectCorner? {
    val box = selectionBox(edit) ?: return null
    return gripsOf(edit).minByOrNull { corner ->
        val at = box.cornerAt(corner)
        (position - Offset(at.x * scale, at.y * scale)).getDistance()
    }?.takeIf { corner ->
        val at = box.cornerAt(corner)
        (position - Offset(at.x * scale, at.y * scale)).getDistance() < within
    }
}

/**
 * The ground an erase will leave behind, one horizontal band at a time.
 *
 * The writer paints nothing over an erased area: it drops the drawing
 * operations inside it, and whatever was *behind* them — the tint of a table
 * cell, a coloured header — survives into the saved file. A preview that
 * painted the area white therefore showed a hole the document never has.
 *
 * One colour for the whole rectangle is not enough either, because an erase
 * dragged across the bottom of a coloured band is green at the top and white
 * underneath. Documents are banded horizontally, so each row takes the
 * commonest colour immediately to its left and right — the commonest, not the
 * average, so a row whose neighbour is a word does not come back grey. A row
 * with nothing to sample inherits the row above it.
 */
private fun android.graphics.Bitmap.backgroundBands(rect: EditRect, scale: Float): List<Color> {
    val left = (rect.left * scale).toInt()
    val top = (rect.top * scale).toInt()
    val right = (rect.right * scale).toInt()
    val bottom = (rect.bottom * scale).toInt()
    if (right <= left || bottom <= top) return emptyList()

    val bands = ArrayList<Color>(((bottom - top) / BAND_HEIGHT_PX) + 1)
    var previous = Color.White
    var y = top
    while (y < bottom) {
        val counts = HashMap<Int, Int>()
        for (offset in SAMPLE_OFFSETS_PX) {
            for (x in intArrayOf(left - offset, right + offset)) {
                if (x < 0 || x >= width || y < 0 || y >= height) continue
                val pixel = getPixel(x, y)
                counts[pixel] = (counts[pixel] ?: 0) + 1
            }
        }
        // Nothing to either side — the rectangle reaches the paper's edge — so
        // this row looks the same as the one above it.
        previous = counts.maxByOrNull { it.value }?.let { Color(it.key) } ?: previous
        bands.add(previous)
        y += BAND_HEIGHT_PX
    }
    return bands
}

/** Paints [bands] down the rectangle, so the ground shows through unchanged. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBands(
    bands: List<Color>,
    topLeft: Offset,
    size: Size,
) {
    if (bands.isEmpty()) {
        drawRect(Color.White, topLeft, size)
        return
    }
    val bandHeight = size.height / bands.size
    bands.forEachIndexed { index, colour ->
        drawRect(
            color = colour,
            topLeft = Offset(topLeft.x, topLeft.y + index * bandHeight),
            // A hair of overlap, so no seam of page shows between two bands.
            size = Size(size.width, bandHeight + 1f),
        )
    }
}

/** The box drawn around a selected edit, or null for a stroke, which has none. */
private fun selectionBox(edit: PageEdit): EditRect? = when (edit) {
    is TextEdit -> EditRect(edit.rect.left, edit.rect.top, edit.rect.width, edit.sizePt * 1.4f)
    is ImageEdit -> edit.rect
    is ShapeEdit -> edit.rect
    is EraseEdit -> edit.rect
    is InkEdit -> edit.points.takeIf { it.isNotEmpty() }?.let { points ->
        val left = points.minOf { it.x }
        val top = points.minOf { it.y }
        EditRect(left, top, points.maxOf { it.x } - left, points.maxOf { it.y } - top)
    }
}

private fun editUnderneath(state: EditUiState, point: EditPoint): PageEdit? =
    state.editsOnPage.lastOrNull { it.boundsContain(point) }

@Composable
private fun PageStrip(page: Int, pageCount: Int, onPage: (Int) -> Unit) {
    LazyRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = IndustryTheme.space.s4),
        horizontalArrangement = Arrangement.spacedBy(IndustryTheme.space.s2),
    ) {
        items(count = pageCount) { index ->
            Box(
                modifier = Modifier
                    .size(width = 44.dp, height = 32.dp)
                    .blueprint(
                        if (index == page) DarkField.interactive else DarkField.line,
                        corners = false,
                    )
                    .clickable { onPage(index) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${index + 1}",
                    style = IndustryTheme.type.label,
                    color = if (index == page) DarkField.onField else DarkField.interactive,
                )
            }
        }
    }
}

@Composable
private fun Toolbar(
    state: EditUiState,
    onTool: (EditTool) -> Unit,
    onShape: (ShapeKind) -> Unit,
    onColor: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(DarkField.fieldDeep)
            .navigationBarsPadding()
            .padding(vertical = IndustryTheme.space.s3),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = IndustryTheme.space.s4),
            horizontalArrangement = Arrangement.spacedBy(IndustryTheme.space.s1),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolButton(stringResource(R.string.edit_tool_text), PmIcons.FileText, state.tool == EditTool.TEXT) {
                onTool(EditTool.TEXT)
            }
            ToolButton(stringResource(R.string.edit_tool_draw), PmIcons.Pencil, state.tool == EditTool.DRAW) {
                onTool(EditTool.DRAW)
            }
            ToolButton(stringResource(R.string.edit_tool_shape), PmIcons.Crop, state.tool == EditTool.SHAPE) {
                onShape(nextShape(state.shape, state.tool))
            }
            ToolButton(stringResource(R.string.edit_tool_image), PmIcons.Image, state.tool == EditTool.IMAGE) {
                onTool(EditTool.IMAGE)
            }
            ToolButton(stringResource(R.string.edit_tool_erase), PmIcons.Trash, state.tool == EditTool.ERASE) {
                onTool(EditTool.ERASE)
            }
            ToolButton(
                stringResource(R.string.edit_tool_pick),
                PmIcons.Eye,
                state.tool == EditTool.PICK_COLOUR,
            ) { onTool(EditTool.PICK_COLOUR) }
        }

        Spacer(Modifier.height(IndustryTheme.space.s3))

        // What this tool will do, in words, because an icon row cannot say it.
        Text(
            text = stringResource(
                when {
                    state.tool == EditTool.PICK_COLOUR -> R.string.edit_hint_pick
                    // Only text can be retyped; saying so over a picture
                    // sends people tapping at something that will not happen.
                    state.selected is TextEdit -> R.string.edit_hint_selected
                    state.selectedId != null -> R.string.edit_hint_selected_object
                    state.tool == EditTool.TEXT -> R.string.edit_hint_text
                    state.tool == EditTool.SHAPE -> shapeLabel(state.shape)
                    else -> R.string.edit_hint_default
                }
            ),
            style = IndustryTheme.type.caption,
            color = DarkField.muted,
            modifier = Modifier.fillMaxWidth().padding(horizontal = IndustryTheme.space.s4),
        )

        Spacer(Modifier.height(IndustryTheme.space.s2))

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = IndustryTheme.space.s4),
            horizontalArrangement = Arrangement.spacedBy(IndustryTheme.space.s3),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.edit_colour),
                style = IndustryTheme.type.label,
                color = DarkField.muted,
            )
            Spacer(Modifier.weight(1f))
            for (colour in PALETTE) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .background(Color(colour))
                        .blueprint(
                            if (colour == state.colorArgb) DarkField.onField else DarkField.line,
                            corners = false,
                            borderWidth = if (colour == state.colorArgb) 2.dp else 1.dp,
                        )
                        .clickable { onColor(colour) },
                )
            }
        }
    }
}

@Composable
private fun RowScope.ToolButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    // Six tools share whatever width the phone has; fixed widths overflowed a
    // 360dp screen and wrapped a label onto two lines.
    val border by animateColorAsState(
        targetValue = if (selected) DarkField.interactive else DarkField.line,
        animationSpec = tween(150),
        label = "toolBorder",
    )
    Column(
        modifier = Modifier
            .weight(1f)
            .blueprint(border, corners = false)
            .clickable(onClick = onClick)
            .padding(vertical = IndustryTheme.space.s2),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PmIcon(icon, tint = if (selected) DarkField.onField else DarkField.interactive, size = 20.dp)
        Spacer(Modifier.height(4.dp))
        Text(
            text = label.uppercase(),
            style = IndustryTheme.type.label,
            color = if (selected) DarkField.onField else DarkField.interactive,
            maxLines = 1,
            overflow = TextOverflow.Clip,
        )
    }
}

/** Tapping the shape tool again cycles through the four shapes. */
private fun nextShape(current: ShapeKind, tool: EditTool): ShapeKind =
    if (tool != EditTool.SHAPE) current else ShapeKind.entries[(current.ordinal + 1) % ShapeKind.entries.size]

private fun shapeLabel(kind: ShapeKind) = when (kind) {
    ShapeKind.RECTANGLE -> R.string.edit_shape_rectangle
    ShapeKind.ELLIPSE -> R.string.edit_shape_ellipse
    ShapeKind.LINE -> R.string.edit_shape_line
    ShapeKind.ARROW -> R.string.edit_shape_arrow
}

/** Ink, not decoration: one dark, and four that stand out on paper. */
private val PALETTE = listOf(
    0xFF1D1F20.toInt(),
    0xFFDC2626.toInt(),
    0xFF2563EB.toInt(),
    0xFF059669.toInt(),
    0xFFF0A323.toInt(),
)

/** The resize corner, and how near a finger has to land to take hold of it. */
/** How far to either side of an erase to look for the colour behind it. */
private val SAMPLE_OFFSETS_PX = intArrayOf(3, 6, 10)

/** Rows this tall share one colour; small enough for a rule, cheap enough to draw. */
private const val BAND_HEIGHT_PX = 2

private const val HANDLE_RADIUS_PX = 16f
private const val HANDLE_TOUCH_PX = 52f

/** Four times is enough to place a mark on a word; beyond that is a pixel hunt. */
private const val MAX_ZOOM = 4f

/** Below this a gesture is a tap, not a drag. */
private const val MIN_DRAG_PX = 12f

/** Two taps inside this are one gesture: the platform's own double-tap window. */
private const val DOUBLE_TAP_MILLIS = 300L

private const val TEXT_MARGIN_PT = 24f
private const val MIN_TEXT_WIDTH_PT = 90f
private const val TEXT_BOX_HEIGHT_PT = 80f
private const val IMAGE_SIDE_PT = 160f
