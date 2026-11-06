package app.pdfmaster.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.design.BlueprintSpinner
import app.pdfmaster.core.design.DarkField
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcon
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.blueprint
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * 05 Reader, 06 with the chrome hidden, and 07 the page-jump grid.
 *
 * A drag that crosses 22% of the viewport commits to the next page and anything
 * shorter springs back over 260ms — the numbers are from the handoff and are the
 * difference between "fast" and "twitchy". A tap that is not a drag toggles the
 * chrome so the page can be read with nothing on top of it.
 */
@Composable
internal fun ReaderScreen(
    state: ReaderUiState,
    loadPage: suspend (Int, Int) -> android.graphics.Bitmap?,
    onPageSettled: (Int) -> Unit,
    onBack: () -> Unit,
    onSubmitPassword: (String) -> Unit,
    onMenuAction: (ReaderMenuAction) -> Unit,
    onNoticeShown: () -> Unit,
    canAsk: Boolean = false,
) {
    state.password?.let { prompt ->
        PasswordScreen(
            prompt = prompt,
            documentName = state.document?.name.orEmpty(),
            onSubmit = onSubmitPassword,
            onBack = onBack,
        )
        return
    }

    if (state.loading) {
        Box(
            modifier = Modifier.fillMaxSize().background(DarkField.field),
            contentAlignment = Alignment.Center,
        ) {
            BlueprintSpinner(trackColor = DarkField.line, indicatorColor = DarkField.interactive)
        }
        return
    }

    if (state.failed || state.pageCount == 0) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(DarkField.field)
                .padding(IndustryTheme.space.screen),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.reader_unavailable),
                style = IndustryTheme.type.body,
                color = DarkField.onField,
            )
            Spacer(Modifier.height(IndustryTheme.space.s6))
            GhostButton(
                text = stringResource(R.string.reader_close),
                onClick = onBack,
                color = DarkField.interactive,
            )
        }
        return
    }

    val pagerState = rememberPagerState(
        initialPage = state.initialPage,
        pageCount = { state.pageCount },
    )
    var chromeVisible by remember { mutableStateOf(true) }
    var showJump by remember { mutableStateOf(false) }
    // While a page is magnified its horizontal drags pan the page instead of
    // turning it; the pager gets the gesture back the moment zoom returns to 1x.
    var pageZoomed by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { onPageSettled(it) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkField.field),
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            pageSpacing = 0.dp,
            userScrollEnabled = !pageZoomed,
            snapPosition = SnapPosition.Start,
            flingBehavior = PagerDefaults.flingBehavior(
                state = pagerState,
                // 22% of the viewport commits the turn.
                snapPositionalThreshold = 0.22f,
                snapAnimationSpec = tween(
                    durationMillis = 260,
                    easing = CubicBezierEasing(0.22f, 0.61f, 0.36f, 1f),
                ),
            ),
        ) { index ->
            PageCard(
                index = index,
                isCurrent = index == pagerState.currentPage,
                loadPage = loadPage,
                onTap = { chromeVisible = !chromeVisible },
                onZoomChange = { zoomed -> pageZoomed = zoomed },
            )
        }

        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(160)) + slideInVertically(tween(160)) { -it / 8 },
            exit = fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DarkField.field.copy(alpha = 0.88f))
                    .statusBarsPadding()
                    .padding(horizontal = IndustryTheme.space.screen, vertical = IndustryTheme.space.s2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GhostButton(
                    text = stringResource(R.string.reader_back),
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
                Box(
                    modifier = Modifier
                        .size(IndustryTheme.space.touch)
                        .clickable { showJump = true },
                    contentAlignment = Alignment.Center,
                ) {
                    PmIcon(
                        PmIcons.Grid,
                        contentDescription = stringResource(R.string.reader_pages),
                        tint = DarkField.interactive,
                    )
                }
                ReaderMenu(unlocked = state.unlocked, canAsk = canAsk, onAction = onMenuAction)
            }
        }

        state.notice?.let { notice ->
            NoticeBar(
                notice = notice,
                onShown = onNoticeShown,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 72.dp),
            )
        }

        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(200)) + slideInVertically(tween(200)) { it / 8 },
            exit = fadeOut(tween(200)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            ReaderBottomBar(
                page = pagerState.currentPage,
                pageCount = state.pageCount,
                onPrevious = {
                    scope.launch {
                        pagerState.animateScrollToPage(
                            (pagerState.currentPage - 1).coerceAtLeast(0),
                        )
                    }
                },
                onNext = {
                    scope.launch {
                        pagerState.animateScrollToPage(
                            (pagerState.currentPage + 1).coerceAtMost(state.pageCount - 1),
                        )
                    }
                },
            )
        }

        if (showJump) {
            PageJumpOverlay(
                pageCount = state.pageCount,
                currentPage = pagerState.currentPage,
                loadPage = loadPage,
                onJump = { target ->
                    showJump = false
                    scope.launch { pagerState.scrollToPage(target) }
                },
                onDismiss = { showJump = false },
            )
        }
    }
}

/** Pinch stops here; past this the page is a wall of pixels, not a document. */
private const val MAX_ZOOM = 4f

/** Where a double tap lands — close enough to read body text on a phone. */
private const val DOUBLE_TAP_ZOOM = 2.5f

/**
 * How much sharper a magnified page is re-rendered. Two is the useful limit:
 * a 1080px-wide page at 2x is ~2160x3050, which stays inside the 4096px GPU
 * texture ceiling and costs ~26MB. Only the page being read is re-rendered;
 * its neighbours in the pager stay at base resolution.
 */
private const val MAX_RENDER_SCALE = 2f
private const val MAX_RENDER_WIDTH_PX = 2400

@Composable
private fun PageCard(
    index: Int,
    isCurrent: Boolean,
    loadPage: suspend (Int, Int) -> android.graphics.Bitmap?,
    onTap: () -> Unit,
    onZoomChange: (Boolean) -> Unit,
) {
    var widthPx by remember { mutableStateOf(0) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    // Panning stops at the edge of the magnified page — it can never be dragged
    // off into the field.
    fun clamp(candidate: Offset, atScale: Float): Offset {
        val maxX = (boxSize.width * (atScale - 1f) / 2f).coerceAtLeast(0f)
        val maxY = (boxSize.height * (atScale - 1f) / 2f).coerceAtLeast(0f)
        return Offset(candidate.x.coerceIn(-maxX, maxX), candidate.y.coerceIn(-maxY, maxY))
    }

    // A page that scrolls away resets, so coming back to it is never a surprise.
    LaunchedEffect(isCurrent) {
        if (!isCurrent) {
            scale = 1f
            offset = Offset.Zero
        }
    }

    // Only the page on screen owns the pager's scroll lock.
    LaunchedEffect(scale, isCurrent) {
        if (isCurrent) onZoomChange(scale > 1.01f)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 26.dp)
            .onSizeChanged {
                widthPx = it.width
                boxSize = it
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { point ->
                        if (scale > 1.01f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            // Keep whatever was under the finger under the finger.
                            val centre = Offset(size.width / 2f, size.height / 2f)
                            scale = DOUBLE_TAP_ZOOM
                            offset = clamp((point - centre) * (1f - DOUBLE_TAP_ZOOM), DOUBLE_TAP_ZOOM)
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                // Deliberately not detectTransformGestures: that waits for touch
                // slop before consuming, and the pager around this page reaches
                // its own slop first, so the pinch would be swallowed as a page
                // turn. A second finger down means zoom, decided immediately.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var event: PointerEvent
                    do {
                        event = awaitPointerEvent()
                        val down = event.changes.count { it.pressed }
                        when {
                            down >= 2 -> {
                                val next = (scale * event.calculateZoom()).coerceIn(1f, MAX_ZOOM)
                                scale = next
                                offset = if (next <= 1.01f) {
                                    Offset.Zero
                                } else {
                                    clamp(offset + event.calculatePan(), next)
                                }
                                event.changes.forEach { if (it.pressed) it.consume() }
                            }
                            // One finger on a magnified page pans it. A finger
                            // that has not moved is left alone, so tap and
                            // double-tap still reach the detector above.
                            down == 1 && scale > 1.01f -> {
                                val pan = event.calculatePan()
                                if (pan != Offset.Zero) {
                                    offset = clamp(offset + pan, scale)
                                    event.changes.forEach { if (it.pressed) it.consume() }
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Coarse steps, so magnifying re-renders at most once rather than on
        // every frame of the pinch.
        val renderScale = if (scale > 1.2f) MAX_RENDER_SCALE else 1f

        // Held rather than produced, so the page already on screen stays visible
        // while a sharper one is rendered underneath it.
        var bitmap by remember(index) { mutableStateOf<android.graphics.Bitmap?>(null) }
        LaunchedEffect(index, widthPx, renderScale) {
            if (widthPx > 0) {
                val target = (widthPx * renderScale).roundToInt().coerceAtMost(MAX_RENDER_WIDTH_PX)
                loadPage(index, target)?.let { bitmap = it }
            }
        }

        val current = bitmap
        if (current == null) {
            BlueprintSpinner(
                size = 36.dp,
                trackColor = DarkField.line,
                indicatorColor = DarkField.interactive,
            )
        } else {
            Image(
                bitmap = current.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    }
                    .background(androidx.compose.ui.graphics.Color.White),
            )
        }
    }
}

@Composable
private fun ReaderBottomBar(
    page: Int,
    pageCount: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(DarkField.field.copy(alpha = 0.88f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(DarkField.line),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = IndustryTheme.space.s4, vertical = IndustryTheme.space.s2),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(IndustryTheme.space.touch)
                    .clickable(enabled = page > 0, onClick = onPrevious),
                contentAlignment = Alignment.Center,
            ) {
                PmIcon(
                    PmIcons.ChevronLeft,
                    contentDescription = stringResource(R.string.reader_previous),
                    tint = if (page > 0) DarkField.interactive else DarkField.interactive.copy(alpha = 0.35f),
                )
            }

            // The tick strip: one mark per page, the current one lit.
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val maxTicks = 24
                val step = (pageCount / maxTicks.toFloat()).coerceAtLeast(1f)
                val ticks = minOf(pageCount, maxTicks)
                repeat(ticks) { tick ->
                    val represents = (tick * step).toInt()
                    val active = page >= represents && page < ((tick + 1) * step).toInt().coerceAtLeast(represents + 1)
                    Box(
                        modifier = Modifier
                            .width(if (active) 10.dp else 6.dp)
                            .height(2.dp)
                            .background(
                                if (active) DarkField.onField else DarkField.onField.copy(alpha = 0.3f)
                            ),
                    )
                }
            }

            Text(
                text = stringResource(R.string.reader_page_of, page + 1, pageCount),
                style = IndustryTheme.type.label,
                color = DarkField.onField,
                modifier = Modifier.padding(horizontal = IndustryTheme.space.s3),
            )

            Box(
                modifier = Modifier
                    .size(IndustryTheme.space.touch)
                    .clickable(enabled = page < pageCount - 1, onClick = onNext),
                contentAlignment = Alignment.Center,
            ) {
                PmIcon(
                    PmIcons.ChevronRight,
                    contentDescription = stringResource(R.string.reader_next),
                    tint = if (page < pageCount - 1) DarkField.interactive else DarkField.interactive.copy(alpha = 0.35f),
                )
            }
        }
    }
}

/** 07 Page jump — a 3-up grid over the reader. */
@Composable
private fun PageJumpOverlay(
    pageCount: Int,
    currentPage: Int,
    loadPage: suspend (Int, Int) -> android.graphics.Bitmap?,
    onJump: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkField.fieldDeep.copy(alpha = 0.97f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
    ) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = IndustryTheme.space.screen, vertical = IndustryTheme.space.s3),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.reader_jump_title).uppercase(),
                    style = IndustryTheme.type.screenTitle,
                    color = DarkField.onField,
                    modifier = Modifier.weight(1f),
                )
                GhostButton(
                    text = stringResource(R.string.reader_close),
                    onClick = onDismiss,
                    color = DarkField.interactive,
                )
            }

            androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(3),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(IndustryTheme.space.screen),
                horizontalArrangement = Arrangement.spacedBy(IndustryTheme.space.s3),
                verticalArrangement = Arrangement.spacedBy(IndustryTheme.space.s3),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(count = pageCount) { index ->
                    JumpTile(
                        index = index,
                        isCurrent = index == currentPage,
                        loadPage = loadPage,
                        onClick = { onJump(index) },
                    )
                }
            }
        }
    }
}

@Composable
private fun JumpTile(
    index: Int,
    isCurrent: Boolean,
    loadPage: suspend (Int, Int) -> android.graphics.Bitmap?,
    onClick: () -> Unit,
) {
    val thumbWidthPx = with(LocalDensity.current) { 110.dp.roundToPx() }
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, index) {
        value = loadPage(index, thumbWidthPx)
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp)
                .background(DarkField.panel)
                .blueprint(
                    if (isCurrent) DarkField.interactive else DarkField.line,
                    corners = false,
                    borderWidth = if (isCurrent) 2.dp else 1.dp,
                )
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            bitmap?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "${index + 1}",
            style = IndustryTheme.type.label,
            color = if (isCurrent) DarkField.onField else DarkField.interactive,
        )
    }
}
