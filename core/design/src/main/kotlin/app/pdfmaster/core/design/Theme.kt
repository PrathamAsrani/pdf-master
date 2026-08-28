package app.pdfmaster.core.design

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.TextStyle
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography

val LocalIndustryColors = staticCompositionLocalOf { IndustryLightColors }
val LocalIndustryType = staticCompositionLocalOf { IndustryType() }
val LocalIndustrySpace = staticCompositionLocalOf { IndustrySpace() }

/**
 * The design system's access point. Feature code reads `IndustryTheme.colors`,
 * `.type` and `.space` and nothing else — no raw hex, no magic dp for a token.
 */
object IndustryTheme {
    val colors: IndustryColors
        @Composable @ReadOnlyComposable get() = LocalIndustryColors.current
    val type: IndustryType
        @Composable @ReadOnlyComposable get() = LocalIndustryType.current
    val space: IndustrySpace
        @Composable @ReadOnlyComposable get() = LocalIndustrySpace.current
}

/** Every corner in this system is square. Only the shutter and spinner are round. */
private val Square = RoundedCornerShape(0.dp)

private val SquareShapes = Shapes(
    extraSmall = Square,
    small = Square,
    medium = Square,
    large = Square,
    extraLarge = Square,
)

@Composable
fun PdfMasterTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) IndustryDarkColors else IndustryLightColors
    val type = IndustryType()

    // Material3 sits underneath for the few primitives we borrow (ripple, text
    // fields, sheets). It is mapped onto the Industry palette so nothing can
    // leak a stock purple.
    val materialColors = if (darkTheme) {
        darkColorScheme(
            primary = colors.accent,
            onPrimary = colors.bg,
            background = colors.bg,
            onBackground = colors.text,
            surface = colors.surface,
            onSurface = colors.text,
            outline = colors.divider,
        )
    } else {
        lightColorScheme(
            primary = colors.accent,
            onPrimary = colors.bg,
            background = colors.bg,
            onBackground = colors.text,
            surface = colors.surface,
            onSurface = colors.text,
            outline = colors.divider,
        )
    }

    CompositionLocalProvider(
        LocalIndustryColors provides colors,
        LocalIndustryType provides type,
        LocalIndustrySpace provides IndustrySpace(),
        LocalContentColor provides colors.text,
        LocalTextSelectionColors provides TextSelectionColors(
            handleColor = colors.accent,
            backgroundColor = colors.accent.copy(alpha = 0.3f),
        ),
    ) {
        MaterialTheme(
            colorScheme = materialColors,
            shapes = SquareShapes,
            typography = Typography(bodyMedium = type.body),
            content = content,
        )
    }
}

/** Convenience for the dark-field screens, which do not follow the theme. */
val darkFieldTextStyle: TextStyle
    @Composable get() = IndustryTheme.type.body
