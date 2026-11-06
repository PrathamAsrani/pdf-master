package app.pdfmaster.feature.reader

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.navigation.toRoute
import app.pdfmaster.core.data.AppContainer
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
data class ReaderRoute(val documentId: String)

/** 05 / 06 / 07 — reading a PDF. */
fun NavGraphBuilder.readerGraph(
    container: AppContainer,
    navController: NavController,
    onEditDocument: (String) -> Unit,
    onProtectDocument: (String) -> Unit,
    onOrganiseDocument: (String) -> Unit,
    onAskDocument: ((String) -> Unit)?,
) {
    composable<ReaderRoute> { entry ->
        val route = entry.toRoute<ReaderRoute>()
        val viewModel: ReaderViewModel = viewModel(
            factory = viewModelFactory {
                initializer { ReaderViewModel(container, route.documentId) }
            },
        )
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val scope = rememberCoroutineScope()

        // The system "Save as" dialog: the user picks the folder and the name,
        // and the app writes only to the one file that dialog hands back.
        var saveWithoutPassword by rememberSaveable { mutableStateOf(false) }
        val saveAsLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument(PDF_MIME_TYPE)
        ) { uri ->
            if (uri != null) viewModel.saveAs(uri, saveWithoutPassword)
        }
        val name = state.document?.name.orEmpty().removeSuffix(".pdf")
        val unlockedName = stringResource(R.string.reader_unlocked_file_name, name)

        ReaderScreen(
            state = state,
            loadPage = viewModel::page,
            onPageSettled = viewModel::onPageSettled,
            onBack = { navController.popBackStack() },
            onSubmitPassword = viewModel::submitPassword,
            canAsk = onAskDocument != null,
            onMenuAction = { action ->
                when (action) {
                    ReaderMenuAction.ASK -> state.document?.let { onAskDocument?.invoke(it.id) }
                    ReaderMenuAction.EDIT -> state.document?.let { onEditDocument(it.id) }
                    ReaderMenuAction.PROTECT -> state.document?.let { onProtectDocument(it.id) }
                    ReaderMenuAction.ORGANISE -> state.document?.let { onOrganiseDocument(it.id) }
                    ReaderMenuAction.SHARE -> scope.launch {
                        viewModel.shareUri()?.let { uri ->
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = PDF_MIME_TYPE
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(intent, name))
                        }
                    }
                    ReaderMenuAction.SAVE_AS -> {
                        saveWithoutPassword = false
                        saveAsLauncher.launch("$name.pdf")
                    }
                    ReaderMenuAction.REMOVE_PASSWORD -> {
                        saveWithoutPassword = true
                        saveAsLauncher.launch(unlockedName)
                    }
                }
            },
            onNoticeShown = viewModel::onNoticeShown,
        )
    }
}

private const val PDF_MIME_TYPE = "application/pdf"
