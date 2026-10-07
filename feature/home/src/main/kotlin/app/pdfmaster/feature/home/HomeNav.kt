package app.pdfmaster.feature.home

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.model.DocumentFormat
import app.pdfmaster.core.model.PdfFile
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
object FirstRunRoute

@Serializable
object HomeRoute

@Serializable
object ToolsRoute

@Serializable
object SearchRoute

@Serializable
object SettingsRoute

@Serializable
object AboutRoute

/**
 * Everything the library side of the app owns: first run, home, search,
 * settings, about, and the sheets and dialogs those raise.
 *
 * The two things this feature cannot do itself — open the reader and start a
 * scan — arrive as callbacks, which is what keeps feature modules from
 * depending on each other.
 */
fun NavGraphBuilder.homeGraph(
    container: AppContainer,
    navController: NavController,
    versionName: String,
    onOpenDocument: (String) -> Unit,
    onStartScan: () -> Unit,
    onConvert: () -> Unit,
    onOpenWord: (String) -> Unit,
    onMerge: () -> Unit,
    onSplit: (String) -> Unit,
    onImagesToPdf: () -> Unit,
    onPdfToImages: () -> Unit,
    onOpenSheet: (String) -> Unit,
    onProtect: (String) -> Unit,
    onZip: () -> Unit,
    onOrganise: (String) -> Unit,
) {
    composable<FirstRunRoute> {
        val viewModel = homeViewModel(container)
        FirstRunScreen(
            onStart = {
                viewModel.completeFirstRun()
                navController.navigate(HomeRoute) {
                    popUpTo(FirstRunRoute) { inclusive = true }
                }
            },
        )
    }

    composable<HomeRoute> {
        val viewModel = homeViewModel(container)
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val scope = androidx.compose.runtime.rememberCoroutineScope()

        var actionsFor by remember { mutableStateOf<PdfFile?>(null) }
        var renameFor by remember { mutableStateOf<PdfFile?>(null) }
        var deleteFor by remember { mutableStateOf<PdfFile?>(null) }

        // Save as: the system dialog picks the folder and name; the app writes
        // only to the one file it hands back.
        // Held by id and saveable: the activity may be recreated while the dialog is up.
        var saveAsFor by rememberSaveable { mutableStateOf<String?>(null) }
        val savedMessage = stringResource(R.string.save_as_done)
        val saveFailedMessage = stringResource(R.string.save_as_failed)
        val saveAsLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument(DocumentFormat.PDF.mimeType)
        ) { uri ->
            val document = saveAsFor?.let(container.documents::byId)
            saveAsFor = null
            if (uri != null && document != null) {
                scope.launch {
                    val saved = viewModel.saveAs(document, uri)
                    Toast.makeText(context, if (saved) savedMessage else saveFailedMessage, Toast.LENGTH_SHORT).show()
                }
            }
        }

        // The system document picker: no storage permission, and the app sees
        // only the one file the user chose.
        // One picker for everything the app can read, rather than one per
        // format: the user knows they have a file, not which of two buttons it
        // belongs to. Which viewer opens is decided from the file's bytes — a
        // PDF goes to the reader, a Word file to the Word viewer, and neither
        // is converted just to be looked at.
        var openError by remember { mutableStateOf<String?>(null) }
        val openFileLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                scope.launch {
                    when (container.convertDocument.inspect(uri)) {
                        DocumentFormat.PDF ->
                            container.documents.importExternal(uri)
                                ?.let { onOpenDocument(it.id) }
                                ?: run { openError = "That PDF could not be opened." }

                        DocumentFormat.DOCX -> onOpenWord(uri.toString())

                        // A legacy .xls and a .doc share a container, so the
                        // bytes say only "OLE2". The sheet viewer explains how
                        // to open an old workbook; the Word viewer would fail.
                        DocumentFormat.DOC -> {
                            val name = container.storage.displayNameFor(uri)?.lowercase().orEmpty()
                            if (name.endsWith(".xls") || name.endsWith(".xlt")) onOpenSheet(uri.toString()) else onOpenWord(uri.toString())
                        }

                        DocumentFormat.XLSX -> onOpenSheet(uri.toString())

                        // The picker only offers what this app can read, so a
                        // deck arriving here came from another app's share.
                        DocumentFormat.PPTX ->
                            openError = "PowerPoint files open in the converter. Use Tools to turn one into a PDF."

                        // CSV and TSV have no signature to sniff; the sheet
                        // reader decides from the bytes whether it can read them.
                        null -> if (container.spreadsheets.isSpreadsheet(uri.toString())) {
                            onOpenSheet(uri.toString())
                        } else {
                            openError = "That file is not a PDF, a Word document, a spreadsheet or a CSV file."
                        }
                    }
                }
            }
        }

        HomeScreen(
            state = state,
            onOpenDocument = { onOpenDocument(it.id) },
            onFileActions = { actionsFor = it },
            onSearch = { navController.navigate(SearchRoute) },
            thumbnail = container.documentThumbnails::thumbnail,
        )

        openError?.let { message ->
            MessageDialog(message = message, onDismiss = { openError = null })
        }

        actionsFor?.let { document ->
            FileActionsSheet(
                document = document,
                onRename = { actionsFor = null; renameFor = document },
                onShare = {
                    actionsFor = null
                    scope.launch {
                        viewModel.shareUri(document)?.let { uri ->
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "application/pdf"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(intent, document.name))
                        }
                    }
                },
                onSaveAs = {
                    actionsFor = null
                    saveAsFor = document.id
                    saveAsLauncher.launch(document.name)
                },
                onSplit = { actionsFor = null; onSplit(document.id) },
                onOrganise = { actionsFor = null; onOrganise(document.id) },
                onDelete = { actionsFor = null; deleteFor = document },
                onDismiss = { actionsFor = null },
            )
        }

        renameFor?.let { document ->
            RenameDialog(
                document = document,
                onConfirm = { name ->
                    viewModel.rename(document.id, name)
                    renameFor = null
                },
                onDismiss = { renameFor = null },
            )
        }

        deleteFor?.let { document ->
            DeleteDialog(
                document = document,
                onConfirm = {
                    viewModel.delete(document.id)
                    deleteFor = null
                },
                onDismiss = { deleteFor = null },
            )
        }
    }

    composable<ToolsRoute> {
        val context = LocalContext.current
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        var openError by remember { mutableStateOf<String?>(null) }

        val openFileLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                scope.launch {
                    when (container.convertDocument.inspect(uri)) {
                        DocumentFormat.PDF ->
                            container.documents.importExternal(uri)
                                ?.let { onOpenDocument(it.id) }
                                ?: run { openError = "That PDF could not be opened." }

                        DocumentFormat.DOCX -> onOpenWord(uri.toString())

                        // A legacy .xls and a .doc share a container, so the
                        // bytes say only "OLE2". The sheet viewer explains how
                        // to open an old workbook; the Word viewer would fail.
                        DocumentFormat.DOC -> {
                            val name = container.storage.displayNameFor(uri)?.lowercase().orEmpty()
                            if (name.endsWith(".xls") || name.endsWith(".xlt")) onOpenSheet(uri.toString()) else onOpenWord(uri.toString())
                        }

                        DocumentFormat.XLSX -> onOpenSheet(uri.toString())

                        // The picker only offers what this app can read, so a
                        // deck arriving here came from another app's share.
                        DocumentFormat.PPTX ->
                            openError = "PowerPoint files open in the converter. Use Tools to turn one into a PDF."

                        // CSV and TSV have no signature to sniff; the sheet
                        // reader decides from the bytes whether it can read them.
                        null -> if (container.spreadsheets.isSpreadsheet(uri.toString())) {
                            onOpenSheet(uri.toString())
                        } else {
                            openError = "That file is not a PDF, a Word document, a spreadsheet or a CSV file."
                        }
                    }
                }
            }
        }

        // Splitting needs a document. From the Tools tab there is not one yet,
        // so the picker supplies it — the same route "Open a file" takes, then
        // straight to the split screen rather than to the reader.
        val splitLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                scope.launch {
                    container.documents.importExternal(uri)
                        ?.let { onSplit(it.id) }
                        ?: run { openError = "That PDF could not be opened." }
                }
            }
        }

        // Protecting needs a document too: picked, registered, then protected.
        val protectLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                scope.launch {
                    container.documents.importExternal(uri)
                        ?.let { onProtect(it.id) }
                        ?: run { openError = "That PDF could not be opened." }
                }
            }
        }

        // Organizing needs a document as well: picked, registered, then arranged.
        val organiseLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                scope.launch {
                    container.documents.importExternal(uri)
                        ?.let { onOrganise(it.id) }
                        ?: run { openError = "That PDF could not be opened." }
                }
            }
        }

        ToolsScreen(
            onCreatePdf = onStartScan,
            onOpenExternal = { openFileLauncher.launch(OPENABLE_TYPES) },
            onConvert = onConvert,
            onMerge = onMerge,
            onSplit = { splitLauncher.launch(arrayOf(DocumentFormat.PDF.mimeType)) },
            onImagesToPdf = onImagesToPdf,
            onPdfToImages = onPdfToImages,
            onProtect = { protectLauncher.launch(arrayOf(DocumentFormat.PDF.mimeType)) },
            onZip = onZip,
            onOrganise = { organiseLauncher.launch(arrayOf(DocumentFormat.PDF.mimeType)) },
        )

        openError?.let { message ->
            MessageDialog(message = message, onDismiss = { openError = null })
        }
    }

    composable<SearchRoute> {
        val viewModel = homeViewModel(container)
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        // The query belongs to this screen, not to the library.
        LaunchedEffect(Unit) { viewModel.setQuery("") }
        SearchScreen(
            query = state.query,
            results = state.visibleDocuments,
            onQueryChange = viewModel::setQuery,
            onOpenDocument = { onOpenDocument(it.id) },
            onBack = { navController.popBackStack() },
        )
    }

    composable<SettingsRoute> {
        val viewModel = homeViewModel(container)
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        SettingsScreen(
            settings = state.settings,
            versionName = versionName,
            onPageSize = viewModel::setDefaultPageSize,
            onQuality = viewModel::setDefaultQuality,
            onTheme = viewModel::setThemeMode,
            onAbout = { navController.navigate(AboutRoute) },
        )
    }

    composable<AboutRoute> {
        val viewModel = homeViewModel(container)
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        AboutScreen(
            editPrice = state.editPrice,
            onBack = { navController.popBackStack() },
        )
    }
}

/**
 * Both Word types. The legacy `application/msword` is listed separately because
 * a .doc is not a .docx with an old name — the two share no MIME type and no
 * format.
 */

@Composable
private fun homeViewModel(container: AppContainer): HomeViewModel = viewModel(
    factory = viewModelFactory {
        initializer { HomeViewModel(container) }
    },
)

/**
 * Everything the app can show: PDFs, Word files, spreadsheets and CSV. CSV
 * travels under several names depending on the app that saved it, and some
 * providers label it as Excel's old type, so all of them are listed.
 */
private val OPENABLE_TYPES = arrayOf(
    DocumentFormat.PDF.mimeType,
    DocumentFormat.DOCX.mimeType,
    DocumentFormat.DOC.mimeType,
    DocumentFormat.XLSX.mimeType,
    "text/csv",
    "text/comma-separated-values",
    "text/tab-separated-values",
    "application/csv",
    "application/vnd.ms-excel",
)
