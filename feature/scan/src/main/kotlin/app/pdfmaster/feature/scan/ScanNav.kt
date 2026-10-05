package app.pdfmaster.feature.scan

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.navigation.toRoute
import app.pdfmaster.core.data.AppContainer
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
object ScanGraphRoute

@Serializable
object ArrangeRoute

@Serializable
object CameraRoute

@Serializable
data class CropRoute(val pageId: Long)

@Serializable
object ExportRoute

@Serializable
object DoneRoute

/**
 * 10 → 19: the images-to-PDF flow.
 *
 * It is a nested graph so every screen inside it shares one [ScanViewModel] —
 * the page list has to survive moving between arrange, camera and crop, and it
 * has to be released the moment the whole flow is left.
 */
fun NavGraphBuilder.scanGraph(
    container: AppContainer,
    navController: NavController,
    onOpenDocument: (String) -> Unit,
    onFinished: () -> Unit,
) {
    navigation<ScanGraphRoute>(startDestination = ArrangeRoute) {

        composable<ArrangeRoute> { entry ->
            val viewModel = scanViewModel(entry, navController, container)
            val state by viewModel.uiState.collectAsStateWithLifecycle()

            // Open the add sheet straight away when the flow starts empty:
            // an empty grid with nothing to arrange is not a screen worth showing.
            var showAddSheet by remember { mutableStateOf(state.pages.isEmpty()) }

            val pickImages = rememberLauncherForActivityResult(
                ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK)
            ) { uris ->
                viewModel.addPickedImages(uris)
            }

            ArrangeScreen(
                pages = state.pages,
                loadThumbnail = container.thumbnails::thumbnail,
                onMove = viewModel::movePage,
                onRemove = viewModel::remove,
                onCrop = { pageId -> navController.navigate(CropRoute(pageId)) },
                onAddMore = { showAddSheet = true },
                onCreate = { navController.navigate(ExportRoute) },
                onBack = {
                    viewModel.discard()
                    onFinished()
                },
            )

            if (showAddSheet) {
                AddImagesSheet(
                    onCamera = {
                        showAddSheet = false
                        navController.navigate(CameraRoute)
                    },
                    onGallery = {
                        showAddSheet = false
                        pickImages.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onDismiss = {
                        showAddSheet = false
                        // Dismissing with nothing added means the user backed
                        // out of the whole flow, not just the sheet.
                        if (state.pages.isEmpty()) onFinished()
                    },
                )
            }
        }

        composable<CameraRoute> { entry ->
            val viewModel = scanViewModel(entry, navController, container)
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val context = LocalContext.current

            var granted by remember {
                mutableStateOf(
                    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                )
            }
            var denied by remember { mutableStateOf(false) }
            var asked by remember { mutableStateOf(false) }

            val permissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { result ->
                granted = result
                denied = !result
            }

            val pickImages = rememberLauncherForActivityResult(
                ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK)
            ) { uris ->
                viewModel.addPickedImages(uris)
                navController.popBackStack()
            }

            LaunchedEffect(Unit) {
                // Asked at the point of use, never at launch.
                if (!granted && !asked) {
                    asked = true
                    permissionLauncher.launch(Manifest.permission.CAMERA)
                }
            }

            if (granted) {
                CameraScreen(
                    captures = state.pages,
                    newPageFile = { container.storage.newPageFile() },
                    loadThumbnail = container.thumbnails::thumbnail,
                    onCaptured = viewModel::addCapture,
                    onNext = { navController.popBackStack() },
                    onCancel = { navController.popBackStack() },
                )
            } else if (denied) {
                // A refusal never blocks the app: the gallery route stays open.
                CameraPermissionDialog(
                    denied = true,
                    onAllow = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                    onUseGallery = {
                        pickImages.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onDismiss = { navController.popBackStack() },
                )
            }
        }

        composable<CropRoute> { entry ->
            val viewModel = scanViewModel(entry, navController, container)
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val pageId = entry.toRoute<CropRoute>().pageId
            val page = state.pages.firstOrNull { it.id == pageId }

            if (page == null) {
                LaunchedEffect(Unit) { navController.popBackStack() }
            } else {
                CropScreen(
                    page = page,
                    loadImage = container.thumbnails::sourceImage,
                    onApply = { quad ->
                        viewModel.updateQuad(pageId, quad)
                        navController.popBackStack()
                    },
                    onRotate = { viewModel.rotatePage(pageId) },
                    onCancel = { navController.popBackStack() },
                    detectEdges = viewModel::detectEdges,
                )
            }
        }

        composable<ExportRoute> { entry ->
            val viewModel = scanViewModel(entry, navController, container)
            val state by viewModel.uiState.collectAsStateWithLifecycle()

            LaunchedEffect(state.result) {
                if (state.result != null) {
                    navController.navigate(DoneRoute) {
                        popUpTo(ExportRoute) { inclusive = true }
                    }
                }
            }

            when {
                state.building -> BuildingScreen(
                    totalPages = state.pages.size,
                    builtPages = state.builtPages,
                )

                else -> ExportOptionsScreen(
                    state = state,
                    onFileName = viewModel::setFileName,
                    onPageSize = viewModel::setPageSize,
                    onQuality = viewModel::setQuality,
                    onExport = viewModel::export,
                    onBack = { navController.popBackStack() },
                )
            }
        }

        composable<DoneRoute> { entry ->
            val viewModel = scanViewModel(entry, navController, container)
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val context = LocalContext.current
            val document = state.result

            if (document == null) {
                LaunchedEffect(Unit) { onFinished() }
            } else {
                DoneScreen(
                    document = document,
                    onOpen = {
                        onFinished()
                        onOpenDocument(document.id)
                    },
                    onShare = {
                        document.path?.let { path ->
                            val uri = container.storage.shareUri(File(path))
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "application/pdf"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(intent, document.name))
                        }
                    },
                    onDone = onFinished,
                )
            }
        }
    }
}

/** The picker's ceiling. Well past a realistic document, and it keeps memory sane. */
private const val MAX_PICK = 50

/**
 * One ViewModel for the whole flow, held by the nested graph's back stack entry.
 */
@Composable
private fun scanViewModel(
    entry: NavBackStackEntry,
    navController: NavController,
    container: AppContainer,
): ScanViewModel {
    val parentEntry = remember(entry) { navController.getBackStackEntry(ScanGraphRoute) }
    return viewModel(
        viewModelStoreOwner = parentEntry,
        factory = viewModelFactory { initializer { ScanViewModel(container) } },
    )
}
