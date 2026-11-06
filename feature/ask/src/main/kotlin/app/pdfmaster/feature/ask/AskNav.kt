package app.pdfmaster.feature.ask

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import app.pdfmaster.core.data.AppContainer
import kotlinx.serialization.Serializable

@Serializable
data class AskRoute(val documentId: String)

/** Ask this document — the voice agent. Entered from the reader's ⋮ menu. */
fun NavGraphBuilder.askGraph(container: AppContainer, navController: NavController) {
    composable<AskRoute> { entry ->
        val route = entry.toRoute<AskRoute>()
        val context = LocalContext.current
        val viewModel: AskViewModel = viewModel(
            factory = viewModelFactory { initializer { AskViewModel(container, route.documentId, context.cacheDir) } },
        )
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        // The microphone is asked for at the first tap on "speak", never before.
        val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) viewModel.toggleListening() else viewModel.onMicDenied()
        }

        AskScreen(
            state = state,
            onBack = { navController.popBackStack() },
            onDraft = viewModel::onDraft,
            onSend = viewModel::askTyped,
            onSpeak = {
                val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                if (hasMic || state.phase != AskPhase.IDLE) viewModel.toggleListening() else askMic.launch(Manifest.permission.RECORD_AUDIO)
            },
            onExample = viewModel::ask,
        )
    }
}
