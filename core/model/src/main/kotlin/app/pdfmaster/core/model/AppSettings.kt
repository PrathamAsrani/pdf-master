package app.pdfmaster.core.model

import kotlinx.serialization.Serializable

@Serializable
/**
 * System first, because it is the default and the one most people want: the app
 * follows the phone. Stored by name, so this order is presentation only and
 * reordering cannot change what an existing install has saved.
 */
enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
}

@Serializable
data class AppSettings(
    val firstRunComplete: Boolean = false,
    val defaultPageSize: PageSize = PageSize.A4,
    val defaultQuality: Quality = Quality.BALANCED,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
)
