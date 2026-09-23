package app.pdfmaster.feature.edit

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

/**
 * Keeps an unpaid result off the camera roll.
 *
 * Someone can edit a document, see it finished, and decide to pay — which
 * means the finished thing is on screen before it is paid for. `FLAG_SECURE`
 * is what stops that screen being captured, mirrored or recorded.
 *
 * Blocking and detecting are mutually exclusive, and it is worth knowing why:
 * when the flag is on, the system refuses the screenshot and tells the app
 * nothing, because nothing happened. Android 14's `ScreenCaptureCallback`
 * reports captures that *succeeded*, so it can only fire where the block did
 * not apply — a cast, a mirrored display, an OEM that honours the flag
 * loosely. Both are wired: the flag is the protection, the callback is the
 * fallback that raises the paywall if an image got out anyway.
 *
 * Before Android 14 there is no detection API at all. The old trick was
 * watching the screenshots folder, which needs `READ_MEDIA_IMAGES` — a
 * permission this app will not ask for.
 *
 * Once the document is paid for the flag comes off: it is their file, and
 * fighting a person over a copy of something they bought is just rude.
 */
@Composable
internal fun ProtectScreen(enabled: Boolean, onCaptured: () -> Unit) {
    val activity = LocalContext.current.findActivity() ?: return

    DisposableEffect(activity, enabled) {
        if (enabled) {
            activity.window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE,
            )
        }
        onDispose {
            // Only this screen is protected; the reader and the library are not.
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        DisposableEffect(activity, enabled) {
            val callback = Activity.ScreenCaptureCallback { if (enabled) onCaptured() }
            // Needs DETECT_SCREEN_CAPTURE; a device that refuses it still gets
            // the window flag, which is the protection that matters.
            val registered = runCatching {
                activity.registerScreenCaptureCallback(activity.mainExecutor, callback)
            }.isSuccess
            onDispose {
                if (registered) runCatching { activity.unregisterScreenCaptureCallback(callback) }
            }
        }
    }
}

private fun Context.findActivity(): Activity? {
    var context = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}
