package app.pdfmaster

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.pdfmaster.core.design.IndustryTheme
import androidx.compose.ui.Alignment
import app.pdfmaster.core.design.PdfMasterLockup
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.design.PdfMasterTheme
import app.pdfmaster.core.model.AppSettings
import app.pdfmaster.core.model.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    /** A PDF handed to us by another app, if the activity was opened that way. */
    private val incomingPdf = MutableStateFlow<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        incomingPdf.value = pdfUriFrom(intent)
        val container = application as PdfMasterApp

        setContent {
            val settings by container.settings.settings.collectAsState(initial = null)
            val incoming by incomingPdf.collectAsState()

            val dark = when (settings?.themeMode ?: ThemeMode.SYSTEM) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }

            PdfMasterTheme(darkTheme = dark) {
                // Settings decide the first screen, so wait for the first read
                // rather than showing first-run and yanking it away.
                val loaded = settings
                if (loaded == null) {
                    // The mark, not an empty rectangle. Reading the stored
                    // settings takes a moment on a cold start, and a blank
                    // screen in that moment is the first thing anyone sees of
                    // this app.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(IndustryTheme.colors.bg),
                        contentAlignment = Alignment.Center,
                    ) {
                        PdfMasterLockup(markSize = 44.dp)
                    }
                } else {
                    PdfMasterNavHost(
                        container = container,
                        settings = loaded,
                        versionName = BuildConfig.VERSION_NAME,
                        incomingPdf = incoming,
                        onIncomingHandled = { incomingPdf.value = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pdfUriFrom(intent)?.let { incomingPdf.value = it }
    }

    private fun pdfUriFrom(intent: Intent?): Uri? =
        if (intent?.action == Intent.ACTION_VIEW) intent.data else null
}
