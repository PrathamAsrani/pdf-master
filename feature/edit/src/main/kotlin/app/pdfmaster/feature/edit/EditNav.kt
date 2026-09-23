package app.pdfmaster.feature.edit

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import app.pdfmaster.core.model.EditRect
import android.app.Activity
import android.content.ContextWrapper
import kotlinx.serialization.Serializable

@Serializable
data class EditRoute(val documentId: String)

/**
 * Editing a PDF: add text, pictures, shapes and freehand marks, or take what is
 * there back out.
 *
 * The screen never asks a payment library anything — it asks the entitlement
 * seam, which is free for everyone today.
 */
fun NavGraphBuilder.editGraph(
    container: AppContainer,
    navController: NavController,
    onOpenDocument: (String) -> Unit,
) {
    composable<EditRoute> { entry ->
        val route = entry.toRoute<EditRoute>()
        val viewModel: EditViewModel = viewModel(
            factory = viewModelFactory { initializer { EditViewModel(container, route.documentId) } },
        )
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current
        // The store's payment sheet is an Activity result, so the store needs ours.
        val activity = remember(context) { context.findActivity() }

        // Where the picture the person is about to choose will be placed.
        var placing by remember { mutableStateOf<EditRect?>(null) }
        val imagePicker = rememberLauncherForActivityResult(
            ActivityResultContracts.PickVisualMedia()
        ) { uri ->
            val rect = placing
            placing = null
            if (uri != null && rect != null) viewModel.addImage(rect, uri.toString())
        }

        val savedMessage = stringResource(R.string.edit_saved, state.savedAs?.name ?: "")
        LaunchedEffect(state.savedAs) {
            val saved = state.savedAs ?: return@LaunchedEffect
            Toast.makeText(context, savedMessage, Toast.LENGTH_SHORT).show()
            onOpenDocument(saved.id)
        }
        LaunchedEffect(state.message) {
            val message = state.message ?: return@LaunchedEffect
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            viewModel.onMessageShown()
        }

        EditScreen(
            state = state,
            loadPage = viewModel::page,
            loadPicture = viewModel::picture,
            onTool = viewModel::setTool,
            onShape = viewModel::setShape,
            onColor = viewModel::pickColour,
            onTap = viewModel::tapAt,
            onDoubleTap = viewModel::doubleTapAt,
            onConfirmText = viewModel::confirmText,
            onDismissText = viewModel::dismissText,
            onDelete = viewModel::deleteSelected,
            onMove = viewModel::moveSelected,
            onResize = viewModel::resizeSelected,
            onResizeBy = viewModel::resizeSelectedBy,
            onAddShape = viewModel::addShape,
            onAddInk = viewModel::addInk,
            onAddErase = viewModel::addErase,
            onPickImage = { rect ->
                placing = rect
                imagePicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onUndo = viewModel::undo,
            onSave = viewModel::save,
            onPage = viewModel::goToPage,
            onBack = { navController.popBackStack() },
            onScreenCaptured = viewModel::onScreenCaptured,
            onPay = { activity?.let(viewModel::pay) },
            onDismissPaywall = viewModel::dismissPaywall,
        )
    }
}

private fun android.content.Context.findActivity(): Activity? {
    var context = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}
