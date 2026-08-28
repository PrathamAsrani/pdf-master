package app.pdfmaster.core.design

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * The Industry palette, transcribed from `industry.css`. These nine-step ramps
 * are the whole palette — a screen that needs a colour takes it from here or it
 * does not get one.
 */
@Immutable
data class IndustryColors(
    val bg: Color,
    val surface: Color,
    val text: Color,
    val accent: Color,
    val divider: Color,
    val accent100: Color,
    val accent200: Color,
    val accent300: Color,
    val accent400: Color,
    val accent500: Color,
    val accent600: Color,
    val accent700: Color,
    val accent800: Color,
    val accent900: Color,
    val neutral100: Color,
    val neutral200: Color,
    val neutral300: Color,
    val neutral400: Color,
    val neutral500: Color,
    val neutral600: Color,
    val neutral700: Color,
    val neutral800: Color,
    val neutral900: Color,
    val isDark: Boolean,
) {
    /** Text at a given alpha — the CSS `color-mix(ink, transparent)` idiom. */
    fun ink(alpha: Float): Color = text.copy(alpha = alpha)
}

private val Accent100 = Color(0xFFEEF6FF)
private val Accent200 = Color(0xFFD6EBFF)
private val Accent300 = Color(0xFFB5D9FD)
private val Accent400 = Color(0xFF94BCE3)
private val Accent500 = Color(0xFF749DC4)
private val Accent600 = Color(0xFF597EA3)
private val Accent700 = Color(0xFF416180)
private val Accent800 = Color(0xFF2C455D)
private val Accent900 = Color(0xFF1D2D3D)

private val Neutral100 = Color(0xFFF5F5F8)
private val Neutral200 = Color(0xFFE7E7EA)
private val Neutral300 = Color(0xFFD4D4D7)
private val Neutral400 = Color(0xFFB7B7BA)
private val Neutral500 = Color(0xFF98989B)
private val Neutral600 = Color(0xFF7A7A7D)
private val Neutral700 = Color(0xFF5D5D60)
private val Neutral800 = Color(0xFF424244)
private val Neutral900 = Color(0xFF2B2B2D)

private val Ground = Color(0xFFF2F2F3)
private val Surface = Color(0xFFE9E9EA)
private val Ink = Color(0xFF1D1F20)
private val Steel = Color(0xFF5980A6)

val IndustryLightColors = IndustryColors(
    bg = Ground,
    surface = Surface,
    text = Ink,
    accent = Steel,
    divider = Ink.copy(alpha = 0.16f),
    accent100 = Accent100,
    accent200 = Accent200,
    accent300 = Accent300,
    accent400 = Accent400,
    accent500 = Accent500,
    accent600 = Accent600,
    accent700 = Accent700,
    accent800 = Accent800,
    accent900 = Accent900,
    neutral100 = Neutral100,
    neutral200 = Neutral200,
    neutral300 = Neutral300,
    neutral400 = Neutral400,
    neutral500 = Neutral500,
    neutral600 = Neutral600,
    neutral700 = Neutral700,
    neutral800 = Neutral800,
    neutral900 = Neutral900,
    isDark = false,
)

/**
 * The dark theme is the same drawing on the deep-steel field the reader, camera
 * and crop screens already use — so a dark-mode app is one continuous surface
 * rather than a second design. The ramps invert in lightness; the hues do not move.
 */
val IndustryDarkColors = IndustryLightColors.copy(
    bg = Accent900,
    surface = Accent800,
    text = Ground,
    accent = Accent400,
    divider = Ground.copy(alpha = 0.18f),
    accent100 = Accent900,
    accent200 = Accent800,
    accent300 = Accent700,
    accent400 = Accent600,
    accent600 = Accent400,
    accent700 = Accent300,
    accent800 = Accent200,
    accent900 = Accent100,
    neutral100 = Neutral900,
    neutral200 = Neutral800,
    neutral300 = Neutral700,
    neutral400 = Neutral600,
    neutral600 = Neutral400,
    neutral700 = Neutral300,
    neutral800 = Neutral200,
    neutral900 = Neutral100,
    isDark = true,
)

/**
 * Fixed dark-field colours for the reader, camera and crop screens. These stay
 * put in both themes: those screens are always a dark ground by design.
 */
object DarkField {
    val field = Accent900
    val fieldDeep = Color(0xFF16222E)
    val panel = Accent800
    val line = Accent700
    val onField = Ground
    val interactive = Accent300
    val muted = Accent200
}
