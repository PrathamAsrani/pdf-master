package app.pdfmaster.feature.home

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.model.PdfFile
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
object FirstRunRoute

@Serializable
object HomeRoute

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

        // The system document picker: no storage permission, and the app sees
        // only the one file the user chose.
        val openPdfLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                scope.launch {
                    container.documents.importExternal(uri)?.let { onOpenDocument(it.id) }
                }
            }
        }

        HomeScreen(
            state = state,
            onCreatePdf = onStartScan,
            onOpenDocument = { onOpenDocument(it.id) },
            onFileActions = { actionsFor = it },
            onOpenExternal = { openPdfLauncher.launch(arrayOf("application/pdf")) },
            onSearch = { navController.navigate(SearchRoute) },
            onSettings = { navController.navigate(SettingsRoute) },
        )

        actionsFor?.let { document ->
            FileActionsSheet(
                document = document,
                onRename = { actionsFor = null; renameFor = document },
                onShare = {
                    actionsFor = null
                    viewModel.shareUri(document)?.let { uri ->
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "application/pdf"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, document.name))
                    }
                },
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
            onBack = { navController.popBackStack() },
        )
    }

    composable<AboutRoute> {
        AboutScreen(onBack = { navController.popBackStack() })
    }
}

@Composable
private fun homeViewModel(container: AppContainer): HomeViewModel = viewModel(
    factory = viewModelFactory {
        initializer { HomeViewModel(container) }
    },
)
