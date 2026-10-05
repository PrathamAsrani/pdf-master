package app.pdfmaster.feature.scan

import android.content.Context
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import java.util.concurrent.TimeUnit
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import app.pdfmaster.core.design.DarkField
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcon
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.blueprint
import app.pdfmaster.core.model.ScanPage
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * 12 Camera.
 *
 * The camera is bound to this screen's lifecycle and to nothing else: leave the
 * screen and it is released. Each shot appends a page and the count goes up;
 * NEXT stays dim until there is something to take forward.
 */
@Composable
internal fun CameraScreen(
    captures: List<ScanPage>,
    newPageFile: () -> File,
    loadThumbnail: suspend (ScanPage, Int) -> android.graphics.Bitmap?,
    onCaptured: (File) -> Unit,
    onNext: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var flashOn by remember { mutableStateOf(false) }
    var capturing by remember { mutableStateOf(false) }
    var zoomRatio by remember { mutableFloatStateOf(1f) }
    var minZoom by remember { mutableFloatStateOf(1f) }
    var maxZoom by remember { mutableFloatStateOf(1f) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val shutterLabel = stringResource(R.string.camera_shutter)

    // FIT, not FILL: the preview shows the whole 4:3 frame the photo is taken
    // at, so what is inside the guide on screen is what lands on the page.
    // Filling the box cropped the preview and the photo then held more than
    // anyone had seen.
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }

    DisposableEffect(lifecycleOwner) {
        val provider = ProcessCameraProvider.getInstance(context)
        provider.addListener({
            runCatching {
                val cameraProvider = provider.get()
                val preview = Preview.Builder()
                    .setResolutionSelector(fourThree(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY))
                    .build()
                    .also { it.surfaceProvider = previewView.surfaceProvider }
                // The settings that make text sharp: the sensor's full 4:3
                // frame at its highest resolution, the quality pipeline (which
                // lets the camera focus, expose and denoise properly before the
                // shot instead of grabbing the next frame), and JPEG at 95 so
                // fine print is not smeared into blocks.
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setResolutionSelector(fourThree(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY))
                    .setJpegQuality(JPEG_QUALITY)
                    .build()
                cameraProvider.unbindAll()
                val bound = cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    capture,
                )
                bound.cameraInfo.zoomState.observe(lifecycleOwner) { state ->
                    zoomRatio = state.zoomRatio
                    minZoom = state.minZoomRatio
                    maxZoom = state.maxZoomRatio
                }
                camera = bound
                imageCapture = capture
            }
        }, ContextCompat.getMainExecutor(context))

        onDispose {
            runCatching { provider.get().unbindAll() }
            imageCapture = null
            camera = null
        }
    }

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
                text = stringResource(R.string.camera_cancel),
                onClick = onCancel,
                color = DarkField.interactive,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = stringResource(R.string.camera_count, captures.size).uppercase(),
                style = IndustryTheme.type.label,
                color = DarkField.interactive,
            )
        }

        // Viewfinder with the alignment guide inside it, at the photo's own 3:4.
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = IndustryTheme.space.s4),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .aspectRatio(PREVIEW_ASPECT)
                    .blueprint(DarkField.line, corners = false),
            ) {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 18.dp, vertical = 24.dp)
                        .drawBehind {
                            drawRect(
                                color = DarkField.interactive,
                                style = Stroke(width = 1.5.dp.toPx()),
                            )
                        },
                )
                // Gestures over the preview: pinch to zoom, tap to focus there.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(camera) {
                            detectTransformGestures { _, _, scale, _ ->
                                val target = CameraZoom.pinch(zoomRatio, scale, minZoom, maxZoom)
                                camera?.cameraControl?.setZoomRatio(target)
                            }
                        }
                        .pointerInput(camera) {
                            detectTapGestures { tap ->
                                val control = camera?.cameraControl ?: return@detectTapGestures
                                val point = previewView.meteringPointFactory.createPoint(tap.x, tap.y)
                                val action = FocusMeteringAction.Builder(
                                    point,
                                    FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE,
                                ).setAutoCancelDuration(FOCUS_HOLD_SECONDS, TimeUnit.SECONDS).build()
                                control.startFocusAndMetering(action)
                                focusPoint = tap
                            }
                        }
                        .drawBehind {
                            focusPoint?.let { p ->
                                drawCircle(
                                    color = DarkField.onField,
                                    radius = 34.dp.toPx(),
                                    center = p,
                                    style = Stroke(width = 1.5.dp.toPx()),
                                )
                            }
                        },
                )
                ZoomChips(
                    ratio = zoomRatio,
                    min = minZoom,
                    max = maxZoom,
                    onSelect = { camera?.cameraControl?.setZoomRatio(it) },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 32.dp),
                )
            }
        }
        // The focus ring fades out once the camera has had time to settle.
        LaunchedEffect(focusPoint) {
            if (focusPoint != null) {
                kotlinx.coroutines.delay(FOCUS_RING_MS)
                focusPoint = null
            }
        }

        // Capture strip.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .padding(horizontal = IndustryTheme.space.s4, vertical = IndustryTheme.space.s2),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (captures.isEmpty()) {
                Text(
                    text = stringResource(R.string.camera_empty),
                    style = IndustryTheme.type.caption,
                    color = DarkField.muted.copy(alpha = 0.7f),
                )
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(captures, key = { it.id }) { page ->
                        val thumb by produceState<android.graphics.Bitmap?>(initialValue = null, page.id) {
                            value = loadThumbnail(page, 120)
                        }
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(46.dp)
                                .background(DarkField.panel)
                                .blueprint(DarkField.line, corners = false),
                        ) {
                            thumb?.let {
                                Image(
                                    bitmap = it.asImageBitmap(),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = IndustryTheme.space.screen, vertical = IndustryTheme.space.s4),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .width(80.dp)
                    .clickable { flashOn = !flashOn },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                PmIcon(
                    PmIcons.Flash,
                    tint = if (flashOn) DarkField.onField else DarkField.interactive,
                    size = 16.dp,
                )
                Text(
                    text = stringResource(R.string.camera_flash).uppercase(),
                    style = IndustryTheme.type.label,
                    color = if (flashOn) DarkField.onField else DarkField.interactive,
                )
            }

            Spacer(Modifier.weight(1f))

            // The shutter is one of only two round objects in the whole app.
            Box(
                modifier = Modifier
                    .size(70.dp)
                    .alpha(if (capturing) 0.4f else 1f)
                    .semantics { contentDescription = shutterLabel }
                    .clip(CircleShape)
                    .drawBehind {
                        drawCircle(
                            color = DarkField.onField,
                            style = Stroke(width = 3.dp.toPx()),
                        )
                        drawCircle(
                            color = DarkField.onField,
                            radius = size.minDimension / 2f - 9.dp.toPx(),
                        )
                    }
                    .clickable(enabled = !capturing) {
                        val capture = imageCapture ?: return@clickable
                        capturing = true
                        val target = newPageFile()
                        capture.flashMode =
                            if (flashOn) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
                        scope.launch {
                            val saved = capture.takePictureTo(context, target)
                            capturing = false
                            if (saved) onCaptured(target)
                        }
                    },
            )

            Spacer(Modifier.weight(1f))

            Box(modifier = Modifier.width(80.dp), contentAlignment = Alignment.CenterEnd) {
                GhostButton(
                    text = stringResource(R.string.camera_next),
                    onClick = onNext,
                    enabled = captures.isNotEmpty(),
                    color = DarkField.onField,
                )
            }
        }
    }
}

/**
 * Zoom steps over the preview, with the live ratio while pinching between
 * them. Round, like the system camera's — the one place in the viewfinder a
 * square chip would read as a button for something else.
 */
@Composable
private fun ZoomChips(ratio: Float, min: Float, max: Float, onSelect: (Float) -> Unit, modifier: Modifier = Modifier) {
    val presets = CameraZoom.presets(min, max)
    if (presets.size < 2) return
    val selected = CameraZoom.selectedPreset(ratio, presets)
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(DarkField.fieldDeep.copy(alpha = 0.72f))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        presets.forEach { preset ->
            val lit = selected == preset
            // Between steps, the nearest step below shows the live ratio instead.
            val showsLive = selected == null && preset == presets.lastOrNull { it <= ratio }
            val text = if (showsLive) CameraZoom.label(ratio) else CameraZoom.label(preset)
            val description = stringResource(R.string.camera_zoom_to, CameraZoom.label(preset))
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (lit || showsLive) DarkField.onField.copy(alpha = 0.92f) else androidx.compose.ui.graphics.Color.Transparent)
                    .semantics { contentDescription = description }
                    .clickable { onSelect(preset) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = text,
                    style = IndustryTheme.type.label,
                    color = if (lit || showsLive) DarkField.field else DarkField.onField,
                )
            }
        }
    }
}

/** 4:3 — the sensor's own shape, so nothing is cropped away — at [strategy]. */
private fun fourThree(strategy: ResolutionStrategy) = ResolutionSelector.Builder()
    .setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO))
    .setResolutionStrategy(strategy)
    .build()

private const val JPEG_QUALITY = 95
private const val PREVIEW_ASPECT = 3f / 4f
private const val FOCUS_HOLD_SECONDS = 5L
private const val FOCUS_RING_MS = 1200L

/** Bridges CameraX's callback API to a suspend call. */
private suspend fun ImageCapture.takePictureTo(context: Context, target: File): Boolean =
    suspendCoroutine { continuation ->
        val options = ImageCapture.OutputFileOptions.Builder(target).build()
        takePicture(
            options,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    continuation.resume(true)
                }

                override fun onError(exception: ImageCaptureException) {
                    continuation.resume(false)
                }
            },
        )
    }
