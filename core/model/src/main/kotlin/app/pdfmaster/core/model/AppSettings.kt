package app.pdfmaster.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ThemeMode(val label: String) {
    LIGHT("Light"),
    DARK("Dark"),
    SYSTEM("System"),
}

@Serializable
data class AppSettings(
    val firstRunComplete: Boolean = false,
    val defaultPageSize: PageSize = PageSize.A4,
    val defaultQuality: Quality = Quality.BALANCED,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
)
