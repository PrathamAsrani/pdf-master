package app.pdfmaster

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import app.pdfmaster.core.data.AppContainer

// Ask this document is debug-only until it can ship; see app/build.gradle.kts.
internal fun askEntry(navController: NavController): ((String) -> Unit)? = null

@Suppress("UnusedReceiverParameter", "UNUSED_PARAMETER")
internal fun NavGraphBuilder.optionalAskGraph(container: AppContainer, navController: NavController) = Unit
