package app.pdfmaster

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.feature.ask.AskRoute
import app.pdfmaster.feature.ask.askGraph

internal fun askEntry(navController: NavController): ((String) -> Unit)? =
    { id -> navController.navigate(AskRoute(id)) }

internal fun NavGraphBuilder.optionalAskGraph(container: AppContainer, navController: NavController) {
    askGraph(container = container, navController = navController)
}
