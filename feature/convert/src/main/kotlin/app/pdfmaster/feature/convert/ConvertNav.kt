package app.pdfmaster.feature.convert

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.model.DocumentFormat
import kotlinx.serialization.Serializable

@Serializable
data object ConvertRoute

/**
 * The converter's one entry point.
 *
 * Opening the finished PDF is the reader's job, so it leaves here as a callback
 * rather than a dependency — feature modules do not know about each other.
 */
fun NavGraphBuilder.convertGraph(
    container: AppContainer,
    navController: NavController,
    onOpenDocument: (String) -> Unit,
    onOpenWord: (String) -> Unit,
    onOpenSheet: (String) -> Unit,
) {
    composable<ConvertRoute> {
        val viewModel = convertViewModel(container)
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current

        // The system picker: no storage permission, and the app is handed
        // exactly the one file the user chose and nothing else.
        val picker = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri -> if (uri != null) viewModel.choose(uri) }

        ConvertScreen(
            state = state,
            onBack = { navController.popBackStack() },
            onChooseFile = { picker.launch(PICKER_TYPES) },
            onConvert = viewModel::convert,
            onChooseTarget = viewModel::chooseTarget,
            onOpenResult = {
                val result = state.result ?: return@ConvertScreen
                when (result.format) {
                    DocumentFormat.PDF -> result.document?.let { onOpenDocument(it.id) }
                    DocumentFormat.DOCX, DocumentFormat.DOC ->
                        onOpenWord(result.file.absolutePath)
                    DocumentFormat.XLSX -> onOpenSheet(result.file.absolutePath)
                    // A .pptx is shared or saved, not opened: this app has no
                    // slide viewer, and pretending otherwise would open one
                    // that cannot show it.
                    DocumentFormat.PPTX -> Unit
                }
            },
            onShareResult = {
                val result = state.result ?: return@ConvertScreen
                viewModel.shareUri()?.let { uri ->
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = result.format.mimeType
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, result.file.name))
                }
            },
            onStartOver = viewModel::reset,
        )
    }
}

/**
 * Both Word types plus PDF. The legacy `application/msword` is listed
 * separately because a .doc is not a .docx with an old name — the two share no
 * MIME type and no format.
 */
private val PICKER_TYPES = arrayOf(
    DocumentFormat.PDF.mimeType,
    DocumentFormat.DOCX.mimeType,
    DocumentFormat.DOC.mimeType,
    DocumentFormat.PPTX.mimeType,
    DocumentFormat.XLSX.mimeType,
)

@Composable
private fun convertViewModel(container: AppContainer): ConvertViewModel {
    val factory = remember(container) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                ConvertViewModel(container) as T
        }
    }
    return viewModel(factory = factory)
}
