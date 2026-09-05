package app.pdfmaster.feature.reader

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

@Serializable
data class ReaderRoute(val documentId: String)

/** 05 / 06 / 07 — reading a PDF. */
fun NavGraphBuilder.readerGraph(
    container: AppContainer,
    navController: NavController,
) {
    composable<ReaderRoute> { entry ->
        val route = entry.toRoute<ReaderRoute>()
        val viewModel: ReaderViewModel = viewModel(
            factory = viewModelFactory {
                initializer { ReaderViewModel(container, route.documentId) }
            },
        )
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val askState by viewModel.askState.collectAsStateWithLifecycle()

        ReaderScreen(
            state = state,
            askState = askState,
            loadPage = viewModel::page,
            onPageSettled = viewModel::onPageSettled,
            onAskOpened = viewModel::onAskOpened,
            onAskDismissed = viewModel::onAskDismissed,
            onAsk = viewModel::ask,
            onBack = { navController.popBackStack() },
        )
    }
}
