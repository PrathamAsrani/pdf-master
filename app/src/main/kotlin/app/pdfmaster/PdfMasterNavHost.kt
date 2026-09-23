package app.pdfmaster

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.model.AppSettings
import app.pdfmaster.feature.convert.ConvertRoute
import app.pdfmaster.feature.convert.convertGraph
import app.pdfmaster.feature.edit.EditRoute
import app.pdfmaster.feature.edit.editGraph
import app.pdfmaster.feature.home.FirstRunRoute
import app.pdfmaster.feature.home.HomeRoute
import app.pdfmaster.feature.home.homeGraph
import app.pdfmaster.feature.reader.ReaderRoute
import app.pdfmaster.feature.reader.readerGraph
import app.pdfmaster.feature.scan.ScanGraphRoute
import app.pdfmaster.feature.scan.scanGraph
import app.pdfmaster.feature.word.WordRoute
import app.pdfmaster.feature.word.wordGraph
import kotlinx.coroutines.launch

/**
 * The only place the five feature graphs meet. Each one is handed the object
 * graph and the callbacks it needs; none of them knows the others exist.
 */
@Composable
fun PdfMasterNavHost(
    container: AppContainer,
    settings: AppSettings,
    versionName: String,
    incomingPdf: Uri?,
    onIncomingHandled: () -> Unit,
) {
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()

    // A PDF opened from another app goes straight to the reader.
    LaunchedEffect(incomingPdf) {
        val uri = incomingPdf ?: return@LaunchedEffect
        onIncomingHandled()
        scope.launch {
            container.documents.importExternal(uri)?.let { document ->
                navController.navigate(ReaderRoute(document.id))
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = if (settings.firstRunComplete) HomeRoute else FirstRunRoute,
        modifier = Modifier
            .fillMaxSize()
            .background(IndustryTheme.colors.bg),
    ) {
        homeGraph(
            container = container,
            navController = navController,
            versionName = versionName,
            onOpenDocument = { id -> navController.navigate(ReaderRoute(id)) },
            onStartScan = { navController.navigate(ScanGraphRoute) },
            onConvert = { navController.navigate(ConvertRoute) },
            onOpenWord = { source -> navController.navigate(WordRoute(source)) },
        )

        readerGraph(
            container = container,
            navController = navController,
            onEditDocument = { id -> navController.navigate(EditRoute(id)) },
        )

        editGraph(
            container = container,
            navController = navController,
            // The edited copy is a new document, so it opens in the reader and
            // the editor is left behind rather than sitting under it.
            onOpenDocument = { id ->
                navController.navigate(ReaderRoute(id)) {
                    popUpTo(ReaderRoute(id)) { inclusive = true }
                }
            },
        )

        convertGraph(
            container = container,
            navController = navController,
            onOpenDocument = { id -> navController.navigate(ReaderRoute(id)) },
            // A converted .docx is opened by the Word viewer rather than handed
            // to another app: there may be no such app installed, and reading it
            // here is the whole reason the viewer exists.
            onOpenWord = { source -> navController.navigate(WordRoute(source)) },
        )

        wordGraph(
            navController = navController,
            container = container,
        )

        scanGraph(
            container = container,
            navController = navController,
            onOpenDocument = { id -> navController.navigate(ReaderRoute(id)) },
            onFinished = {
                navController.popBackStack(route = ScanGraphRoute, inclusive = true)
            },
        )
    }
}
