package app.pdfmaster

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.currentBackStackEntryAsState
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.Tab
import app.pdfmaster.core.design.TabBar
import app.pdfmaster.feature.home.SettingsRoute
import app.pdfmaster.feature.home.ToolsRoute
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
import app.pdfmaster.feature.images.ImagesToPdfRoute
import app.pdfmaster.feature.images.PdfToImagesRoute
import app.pdfmaster.feature.images.imagesGraph
import app.pdfmaster.feature.sheet.SheetRoute
import app.pdfmaster.feature.archive.ArchiveRoute
import app.pdfmaster.feature.archive.archiveGraph
import app.pdfmaster.feature.sheet.sheetGraph
import app.pdfmaster.feature.organise.MergeRoute
import app.pdfmaster.feature.organise.SplitRoute
import app.pdfmaster.feature.organise.ProtectRoute
import app.pdfmaster.feature.organise.OrganiseRoute
import app.pdfmaster.feature.organise.organiseGraph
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

    // The three top-level destinations. The bar is shown on these and nowhere
    // else: a reader, a camera or a crop editor is a place you finish and leave,
    // and a tab bar under it invites you to abandon what you were doing.
    val entry by navController.currentBackStackEntryAsState()
    val route = entry?.destination
    val onATab = TAB_ROUTES.any { tab -> route?.hasRoute(tab) == true }

    fun goToTab(destination: Any) {
        navController.navigate(destination) {
            // Switching tabs never stacks: each one returns to where it was,
            // and the back button from any of them leaves the app rather than
            // walking back through every tab that was ever touched.
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = IndustryTheme.colors.bg,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            AnimatedVisibility(
                visible = onATab,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(120)),
            ) {
                TabBar(
                    tabs = listOf(
                        Tab(
                            label = stringResource(R.string.tab_files),
                            icon = PmIcons.Files,
                            selected = route?.hasRoute(HomeRoute::class) == true,
                            onSelect = { goToTab(HomeRoute) },
                        ),
                        Tab(
                            label = stringResource(R.string.tab_tools),
                            icon = PmIcons.Grid,
                            selected = route?.hasRoute(ToolsRoute::class) == true,
                            onSelect = { goToTab(ToolsRoute) },
                        ),
                        Tab(
                            label = stringResource(R.string.tab_settings),
                            icon = PmIcons.Settings,
                            selected = route?.hasRoute(SettingsRoute::class) == true,
                            onSelect = { goToTab(SettingsRoute) },
                        ),
                    ),
                )
            }
        },
    ) { padding ->
    NavHost(
        navController = navController,
        startDestination = if (settings.firstRunComplete) HomeRoute else FirstRunRoute,
        modifier = Modifier
            .fillMaxSize()
            .padding(bottom = padding.calculateBottomPadding())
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
            onMerge = { navController.navigate(MergeRoute) },
            onSplit = { id -> navController.navigate(SplitRoute(id)) },
            onImagesToPdf = { navController.navigate(ImagesToPdfRoute) },
            onPdfToImages = { navController.navigate(PdfToImagesRoute) },
            onOpenSheet = { source -> navController.navigate(SheetRoute(source)) },
            onProtect = { id -> navController.navigate(ProtectRoute(id)) },
            onZip = { navController.navigate(ArchiveRoute) },
            onOrganise = { id -> navController.navigate(OrganiseRoute(id)) },
        )

        archiveGraph(container = container, navController = navController)

        sheetGraph(navController = navController, container = container)

        imagesGraph(
            container = container,
            navController = navController,
            onOpenDocument = { id ->
                navController.navigate(ReaderRoute(id)) {
                    // The PDF is made; back from the reader goes to Tools, not
                    // to a converter showing a finished job.
                    popUpTo(ImagesToPdfRoute) { inclusive = true }
                }
            },
        )

        organiseGraph(
            container = container,
            navController = navController,
            settings = settings,
            onOpenDocument = { id ->
                navController.navigate(ReaderRoute(id)) {
                    // The merge screen has done its job; going back from the
                    // result should reach the library, not the arranger.
                    popUpTo(MergeRoute) { inclusive = true }
                }
            },
        )

        readerGraph(
            container = container,
            navController = navController,
            onEditDocument = { id -> navController.navigate(EditRoute(id)) },
            onProtectDocument = { id -> navController.navigate(ProtectRoute(id)) },
            onOrganiseDocument = { id -> navController.navigate(OrganiseRoute(id)) },
            onAskDocument = askEntry(navController),
        )

        optionalAskGraph(container, navController)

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
            onOpenSheet = { source -> navController.navigate(SheetRoute(source)) },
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
}

/** The destinations the tab bar belongs to, and the order it shows them in. */
private val TAB_ROUTES = listOf(HomeRoute::class, ToolsRoute::class, SettingsRoute::class)
