package app.pdfmaster.feature.sheet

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
 * Reading a spreadsheet. [source] is a path in this app's storage — a
 * converted workbook — or a content URI from the system picker.
 */
@Serializable
data class SheetRoute(val source: String)

/** The sheet viewer's one entry point. */
fun NavGraphBuilder.sheetGraph(navController: NavController, container: AppContainer) {
    composable<SheetRoute> { entry ->
        val route = entry.toRoute<SheetRoute>()
        val viewModel: SheetViewModel = viewModel(
            factory = viewModelFactory { initializer { SheetViewModel(container, route.source) } },
        )
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        SheetScreen(
            state = state,
            onBack = { navController.popBackStack() },
            onRetry = viewModel::retry,
            onSelectSheet = viewModel::selectSheet,
            onSelectCell = viewModel::selectCell,
        )
    }
}
