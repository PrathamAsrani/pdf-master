package app.pdfmaster.feature.word

import androidx.compose.runtime.getValue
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

/**
 * Reading a Word document.
 *
 * [source] is a path to a file in this app's storage — a converted document,
 * usually — or a content URI from the system picker. One string rather than two
 * fields: a route carries strings either way, and which of the two it is stops
 * mattering the moment the file has been opened.
 */
@Serializable
data class WordRoute(val source: String)

/** The Word viewer's one entry point. */
fun NavGraphBuilder.wordGraph(navController: NavController, container: AppContainer) {
    composable<WordRoute> { entry ->
        val route = entry.toRoute<WordRoute>()
        val viewModel: WordViewModel = viewModel(
            factory = viewModelFactory {
                initializer { WordViewModel(container, route.source) }
            },
        )
        val state by viewModel.uiState.collectAsStateWithLifecycle()

        WordScreen(
            state = state,
            onLayoutChange = viewModel::setLayout,
            onRetry = viewModel::retry,
            onBack = { navController.popBackStack() },
        )
    }
}
