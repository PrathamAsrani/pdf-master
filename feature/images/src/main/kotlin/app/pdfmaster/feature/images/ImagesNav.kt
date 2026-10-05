package app.pdfmaster.feature.images

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.model.DocumentFormat
import app.pdfmaster.core.model.ScanPage
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
data object ImagesToPdfRoute

@Serializable
data object PdfToImagesRoute

/**
 * JPG to PDF and PDF to JPG — one module, since both are about pictures and
 * PDFs meeting, and neither needs anything the other feature modules own.
 * Opening a finished PDF is the reader's job, so it leaves as a callback.
 */
fun NavGraphBuilder.imagesGraph(
    container: AppContainer,
    navController: NavController,
    onOpenDocument: (String) -> Unit,
) {
    composable<ImagesToPdfRoute> {
        val viewModel: ImagesToPdfViewModel = viewModel(
            factory = viewModelFactory { initializer { ImagesToPdfViewModel(container) } },
        )
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val scope = rememberCoroutineScope()

        // The photo picker: no permission, and only what the person chose.
        val pickPhotos = rememberLauncherForActivityResult(
            ActivityResultContracts.PickMultipleVisualMedia(pickerLimit()),
        ) { uris -> viewModel.add(uris) }
        // Files, for pictures the photo picker does not show — a JPG in
        // Downloads, or one on a drive.
        val browse = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenMultipleDocuments(),
        ) { uris -> viewModel.add(uris) }

        val saveOne = rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument(DocumentFormat.PDF.mimeType),
        ) { uri ->
            val document = state.saved.singleOrNull()
            if (uri != null && document != null) {
                scope.launch { toastSaved(context, container.transfer.saveAs(document, uri)) }
            }
        }
        val saveAll = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocumentTree(),
        ) { folder ->
            if (folder != null) {
                scope.launch {
                    val files = state.saved.mapNotNull { it.path?.let(::File) }
                    val written = container.transfer.saveToFolder(files, folder, DocumentFormat.PDF.mimeType)
                    toastFolder(context, written, files.size)
                }
            }
        }

        ImagesToPdfScreen(
            state = state,
            onBack = { navController.popBackStack() },
            onChoose = {
                pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onBrowse = { browse.launch(arrayOf("image/*")) },
            onRotate = viewModel::rotate,
            onMove = viewModel::move,
            onRemove = viewModel::remove,
            onPageSize = viewModel::setPageSize,
            onOrientation = viewModel::setOrientation,
            onMargin = viewModel::setMargin,
            onOneFilePerImage = viewModel::setOneFilePerImage,
            onName = viewModel::setName,
            onConvert = viewModel::convert,
            onOpen = { state.saved.singleOrNull()?.let { onOpenDocument(it.id) } },
            onShare = {
                scope.launch {
                    val files = state.saved.mapNotNull { it.path?.let(::File) }
                    share(context, container.transfer.shareUris(files), DocumentFormat.PDF.mimeType)
                }
            },
            onSave = {
                val saved = state.saved
                if (saved.size == 1) saveOne.launch(saved.first().name) else saveAll.launch(null)
            },
            onStartOver = viewModel::startOver,
            thumbnail = { image -> container.thumbnails.thumbnail(ScanPage(id = 0, imagePath = image.path), THUMB_PX) },
        )
    }

    composable<PdfToImagesRoute> {
        val viewModel: PdfToImagesViewModel = viewModel(
            factory = viewModelFactory { initializer { PdfToImagesViewModel(container) } },
        )
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val scope = rememberCoroutineScope()

        val pickPdf = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri -> if (uri != null) viewModel.choose(uri) }

        val saveOne = rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument(JPEG_MIME),
        ) { uri ->
            val file = state.result?.files?.singleOrNull()
            if (uri != null && file != null) {
                scope.launch { toastSaved(context, container.transfer.saveFile(file, uri)) }
            }
        }
        val saveAll = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocumentTree(),
        ) { folder ->
            val files = state.result?.files.orEmpty()
            if (folder != null && files.isNotEmpty()) {
                scope.launch {
                    toastFolder(context, container.transfer.saveToFolder(files, folder, JPEG_MIME), files.size)
                }
            }
        }

        PdfToImagesScreen(
            state = state,
            onBack = { navController.popBackStack() },
            onChoose = { pickPdf.launch(arrayOf(DocumentFormat.PDF.mimeType)) },
            onPassword = viewModel::submitPassword,
            onMode = viewModel::setMode,
            onAllPages = viewModel::setAllPages,
            onPagesText = viewModel::setPagesText,
            onResolution = viewModel::setResolution,
            onRun = viewModel::run,
            onSave = {
                val files = state.result?.files.orEmpty()
                if (files.size == 1) saveOne.launch(files.first().name) else if (files.isNotEmpty()) saveAll.launch(null)
            },
            onShare = {
                scope.launch {
                    share(context, container.transfer.shareUris(state.result?.files.orEmpty()), JPEG_MIME)
                }
            },
            onStartOver = viewModel::startOver,
            thumbnail = { file -> container.thumbnails.thumbnail(ScanPage(id = 0, imagePath = file.absolutePath), THUMB_PX) },
        )
    }
}

/** One file with ACTION_SEND, several with ACTION_SEND_MULTIPLE — some apps accept only the first. */
private fun share(context: Context, uris: List<Uri>, mimeType: String) {
    if (uris.isEmpty()) return
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }
    intent.type = mimeType
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(intent, null))
}

private fun toastSaved(context: Context, ok: Boolean) {
    val message = context.getString(if (ok) R.string.saved_copy else R.string.save_failed)
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

private fun toastFolder(context: Context, written: Int, total: Int) {
    val message = if (written == 0) {
        context.getString(R.string.save_failed)
    } else {
        context.getString(R.string.saved_to_folder, written, total)
    }
    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
}

private const val JPEG_MIME = "image/jpeg"

/**
 * The system photo picker's own ceiling on one pick. Asking for more than the
 * device allows is not clamped — AndroidX refuses to launch the picker at all.
 */
private fun pickerLimit(): Int = runCatching { MediaStore.getPickImagesMaxLimit() }
    .getOrDefault(FALLBACK_PICKER_LIMIT)
    .coerceIn(2, ImagesToPdfViewModel.MAX_IMAGES)

private const val FALLBACK_PICKER_LIMIT = 100

private const val THUMB_PX = 256
