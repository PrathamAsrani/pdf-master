package app.pdfmaster.feature.archive

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.pdfmaster.core.data.AppContainer
import kotlinx.serialization.Serializable

@Serializable
data object ArchiveRoute

/** Create ZIP's one entry point. */
fun NavGraphBuilder.archiveGraph(container: AppContainer, navController: NavController) {
    composable<ArchiveRoute> {
        val viewModel: ArchiveViewModel = viewModel(factory = viewModelFactory { initializer { ArchiveViewModel(container) } })
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current
        // Any type: "*/*". The system pickers hand over exactly what was chosen.
        val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { viewModel.addFiles(it) }
        val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { viewModel.addFolder(it) }
        val saveZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ZIP_MIME)) { viewModel.create(it) }

        ArchiveScreen(
            state = state,
            onBack = { navController.popBackStack() },
            onAddFiles = { pickFiles.launch(arrayOf("*/*")) },
            onAddFolder = { pickFolder.launch(null) },
            onRemove = viewModel::remove,
            onCompression = viewModel::setCompression,
            onName = viewModel::setName,
            onCreate = { saveZip.launch(state.fileName) },
            onCancel = viewModel::cancel,
            onShare = {
                val uri = state.savedTo ?: return@ArchiveScreen
                val send = Intent(Intent.ACTION_SEND).setType(ZIP_MIME).putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(Intent.createChooser(send, state.fileName))
            },
            onStartOver = viewModel::startOver,
        )
    }
}

private const val ZIP_MIME = "application/zip"
