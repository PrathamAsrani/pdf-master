package app.pdfmaster.feature.organise

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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

        val savedMessage = stringResource(R.string.merge_saved)
        LaunchedEffect(state.saved) {
            val saved = state.saved ?: return@LaunchedEffect
            Toast.makeText(context, savedMessage, Toast.LENGTH_SHORT).show()
            onOpenDocument(saved.id)
        }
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
            onSave = { viewModel.save(MERGED_NAME) },
            onBack = { navController.popBackStack() },
            preview = viewModel::preview,
        )
    }

    composable<SplitRoute> { entry ->
        val route = entry.toRoute<SplitRoute>()
        val viewModel: SplitViewModel = viewModel(
            factory = viewModelFactory { initializer { SplitViewModel(container, route.documentId) } },
        )
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current

        LaunchedEffect(state.savedCount) {
            if (state.savedCount == 0) return@LaunchedEffect
            Toast.makeText(
                context,
                context.getString(R.string.split_saved, state.savedCount),
                Toast.LENGTH_SHORT,
            ).show()
            navController.popBackStack()
        }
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
            onRun = viewModel::run,
            onBack = { navController.popBackStack() },
            page = viewModel::page,
        )
    }
}

/** What a merged document is called before anyone renames it. */
private const val MERGED_NAME = "Merged"
