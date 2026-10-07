package app.pdfmaster.feature.organise

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import app.pdfmaster.core.model.PdfFile
import kotlinx.coroutines.launch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.model.AppSettings
import app.pdfmaster.core.model.DocumentFormat
import app.pdfmaster.core.pdf.PdfOrganiser
import kotlinx.serialization.Serializable

@Serializable
object MergeRoute

@Serializable
data class SplitRoute(val documentId: String)

@Serializable
data class ProtectRoute(val documentId: String)

@Serializable
data class OrganiseRoute(val documentId: String)

/**
 * Merging and splitting.
 *
 * Both are arrangement, not editing, and both write new documents and leave
 * the originals alone — so they share a module, and neither can reach the
 * editor from here.
 */
fun NavGraphBuilder.organiseGraph(
    container: AppContainer,
    navController: NavController,
    settings: AppSettings,
    onOpenDocument: (String) -> Unit,
) {
    composable<MergeRoute> {
        val viewModel: MergeViewModel = viewModel(
            factory = viewModelFactory { initializer { MergeViewModel(container, settings) } },
        )
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current

        val pickPdfs = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenMultipleDocuments()
        ) { uris -> viewModel.addDocuments(uris) }

        // The photo picker, which needs no permission and shows only what the
        // person chose — the same one the scanner uses.
        val pickImages = rememberLauncherForActivityResult(
            ActivityResultContracts.PickMultipleVisualMedia(PdfOrganiser.MAX_DOCUMENTS)
        ) { uris -> viewModel.addImages(uris) }

        var naming by remember { mutableStateOf(false) }
        LaunchedEffect(state.message) {
            val message = state.message ?: return@LaunchedEffect
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            viewModel.dismissMessage()
        }

        MergeScreen(
            state = state,
            onAddDocuments = { pickPdfs.launch(arrayOf(DocumentFormat.PDF.mimeType)) },
            onAddImages = {
                pickImages.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onMoveDocument = viewModel::moveDocument,
            onRemoveDocument = viewModel::removeDocument,
            onContinue = viewModel::goToPages,
            onBackToDocuments = viewModel::goToDocuments,
            onSelectPage = viewModel::selectPage,
            onMovePage = viewModel::movePage,
            onRemovePage = viewModel::removeSelectedPage,
            onSave = { naming = true },
            onBack = { navController.popBackStack() },
            preview = viewModel::preview,
        )

        if (naming) {
            NameDialog(
                title = stringResource(R.string.merge_name_title),
                initial = MERGED_NAME,
                confirmLabel = stringResource(R.string.merge_name_confirm),
                onConfirm = { name ->
                    naming = false
                    viewModel.save(name)
                },
                onDismiss = { naming = false },
            )
        }

        SavedResults(
            container = container,
            documents = state.saved,
            onRename = viewModel::rename,
            onOpen = { onOpenDocument(it.id) },
            onDone = { navController.popBackStack() },
        )
    }

    composable<OrganiseRoute> { entry ->
        val route = entry.toRoute<OrganiseRoute>()
        val viewModel: OrganiseViewModel = viewModel(
            factory = viewModelFactory { initializer { OrganiseViewModel(container, settings, route.documentId) } },
        )
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current

        val pickPdfs = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenMultipleDocuments()
        ) { uris -> viewModel.addDocuments(uris) }
        val pickImages = rememberLauncherForActivityResult(
            ActivityResultContracts.PickMultipleVisualMedia(PdfOrganiser.MAX_DOCUMENTS)
        ) { uris -> viewModel.addImages(uris) }

        var naming by remember { mutableStateOf(false) }
        val messageText = state.message?.let {
            stringResource(
                when (it) {
                    OrganiseMessage.NOT_READ -> R.string.organise_not_read
                    OrganiseMessage.PICTURES_FAILED -> R.string.organise_pictures_failed
                    OrganiseMessage.LAST_PAGE -> R.string.organise_last_page
                    OrganiseMessage.SAVE_FAILED -> R.string.organise_save_failed
                }
            )
        }
        LaunchedEffect(messageText) {
            val message = messageText ?: return@LaunchedEffect
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            viewModel.dismissMessage()
        }

        OrganiseScreen(
            state = state,
            onBack = { navController.popBackStack() },
            onToggle = viewModel::toggle,
            onSelectAll = viewModel::selectAll,
            onMove = viewModel::move,
            onRotate = viewModel::rotate,
            onDelete = viewModel::delete,
            onDuplicate = viewModel::duplicate,
            onUndo = viewModel::undo,
            onAddPdf = { pickPdfs.launch(arrayOf(DocumentFormat.PDF.mimeType)) },
            onAddPictures = {
                pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onAddBlank = viewModel::insertBlank,
            onReverse = viewModel::reverse,
            onDuplex = viewModel::duplex,
            onReset = viewModel::reset,
            onSave = { naming = true },
            preview = viewModel::preview,
        )

        if (naming) {
            NameDialog(
                title = stringResource(R.string.organise_name_title),
                initial = stringResource(
                    R.string.organise_name_suffix,
                    state.document?.name?.removeSuffix(".pdf").orEmpty(),
                ),
                confirmLabel = stringResource(R.string.merge_name_confirm),
                onConfirm = { name ->
                    naming = false
                    viewModel.save(name)
                },
                onDismiss = { naming = false },
            )
        }

        SavedResults(
            container = container,
            documents = state.saved,
            onRename = viewModel::rename,
            onOpen = { document ->
                viewModel.clearSaved()
                navController.popBackStack()
                onOpenDocument(document.id)
            },
            onDone = {
                viewModel.clearSaved()
                navController.popBackStack()
            },
        )
    }

    composable<ProtectRoute> { entry ->
        val route = entry.toRoute<ProtectRoute>()
        val viewModel: ProtectViewModel = viewModel(
            factory = viewModelFactory { initializer { ProtectViewModel(container, route.documentId) } },
        )
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        ProtectScreen(
            state = state,
            onPassword = viewModel::setPassword,
            onConfirm = viewModel::setConfirm,
            onProtect = viewModel::protect,
            onBack = { navController.popBackStack() },
        )
        SavedResults(
            container = container,
            documents = state.saved,
            onRename = viewModel::rename,
            onOpen = { document ->
                viewModel.clearSaved()
                navController.popBackStack()
                onOpenDocument(document.id)
            },
            onDone = {
                viewModel.clearSaved()
                navController.popBackStack()
            },
        )
    }

    composable<SplitRoute> { entry ->
        val route = entry.toRoute<SplitRoute>()
        val viewModel: SplitViewModel = viewModel(
            factory = viewModelFactory { initializer { SplitViewModel(container, route.documentId) } },
        )
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current

        LaunchedEffect(state.message) {
            val message = state.message ?: return@LaunchedEffect
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            viewModel.dismissMessage()
        }

        SplitScreen(
            state = state,
            onMode = viewModel::setMode,
            onRange = viewModel::setRange,
            onAddRange = viewModel::addRange,
            onRemoveRange = viewModel::removeRange,
            onTogglePage = viewModel::togglePage,
            onFileCount = viewModel::setFileCount,
            onPaintWith = viewModel::paintWith,
            onAssignPage = viewModel::assignPage,
            onRun = viewModel::run,
            onBack = { navController.popBackStack() },
            page = viewModel::page,
        )

        SavedResults(
            container = container,
            documents = state.saved,
            onRename = viewModel::rename,
            onOpen = { document ->
                viewModel.clearSaved()
                navController.popBackStack()
                onOpenDocument(document.id)
            },
            onDone = {
                viewModel.clearSaved()
                navController.popBackStack()
            },
        )
    }
}


/**
 * Share, Save as and Rename for documents that were just written.
 *
 * Both screens end the same way, so the sheet and its three actions are built
 * once here. Save as goes through the system's own create-document dialog, so
 * the person picks the destination and the app never needs a storage
 * permission to put a file where they want it.
 */
@Composable
private fun SavedResults(
    container: AppContainer,
    documents: List<PdfFile>,
    onRename: (PdfFile, String) -> Unit,
    onOpen: (PdfFile) -> Unit,
    onDone: () -> Unit,
) {
    if (documents.isEmpty()) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf<PdfFile?>(null) }
    var savingAs by remember { mutableStateOf<PdfFile?>(null) }

    val savedMessage = stringResource(R.string.saved_copied)
    val failedMessage = stringResource(R.string.saved_copy_failed)
    val saveAsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(DocumentFormat.PDF.mimeType)
    ) { uri ->
        val document = savingAs
        savingAs = null
        if (uri != null && document != null) {
            scope.launch {
                val ok = container.transfer.saveAs(document, uri)
                Toast.makeText(context, if (ok) savedMessage else failedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    SavedSheet(
        documents = documents,
        onShare = { document ->
            scope.launch {
                container.transfer.shareUri(document)?.let { uri ->
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = DocumentFormat.PDF.mimeType
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, document.name))
                }
            }
        },
        onSaveAs = { document ->
            savingAs = document
            saveAsLauncher.launch(document.name)
        },
        onRename = { renaming = it },
        onOpen = onOpen,
        onDone = onDone,
    )

    renaming?.let { document ->
        NameDialog(
            title = stringResource(R.string.rename_title),
            initial = document.name.removeSuffix(".pdf"),
            confirmLabel = stringResource(R.string.rename_confirm),
            onConfirm = { name ->
                onRename(document, name)
                renaming = null
            },
            onDismiss = { renaming = null },
        )
    }
}

/** What a merged document is called before anyone renames it. */
private const val MERGED_NAME = "Merged"
