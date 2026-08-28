package app.pdfmaster.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The one solid object on a screen. Uppercase condensed label, square, 54dp.
 */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = IndustryTheme.space.button,
) {
    val colors = IndustryTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val fill = when {
        !enabled -> colors.accent.copy(alpha = 0.45f)
        pressed -> colors.accent700
        else -> colors.accent
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(fill)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text.uppercase(),
            style = IndustryTheme.type.labelLarge,
            color = colors.bg,
        )
    }
}

/** Outlined, transparent — the blueprint counterpart to [PrimaryButton]. */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = IndustryTheme.space.touch,
    borderColor: Color = IndustryTheme.colors.divider,
    contentColor: Color = IndustryTheme.colors.text,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(if (pressed) contentColor.copy(alpha = 0.1f) else Color.Transparent)
            .blueprint(borderColor, corners = false)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text.uppercase(),
            style = IndustryTheme.type.labelLarge,
            color = if (enabled) contentColor else contentColor.copy(alpha = 0.45f),
        )
    }
}

/** Text-only action, used in headers (BACK / CANCEL / APPLY). */
@Composable
fun GhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = IndustryTheme.colors.accent700,
    leading: ImageVector? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = IndustryTheme.space.touch)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (leading != null) {
            PmIcon(leading, tint = if (enabled) color else color.copy(alpha = 0.45f), size = 16.dp)
        }
        Text(
            text = text.uppercase(),
            style = IndustryTheme.type.labelLarge,
            color = if (enabled) color else color.copy(alpha = 0.45f),
        )
    }
}

/** Square 44dp icon control with a hairline frame. */
@Composable
fun IconFrameButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = IndustryTheme.colors.text,
    borderColor: Color = IndustryTheme.colors.divider,
    size: Dp = IndustryTheme.space.touch,
) {
    Box(
        modifier = modifier
            .size(size)
            .blueprint(borderColor, corners = false)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        PmIcon(icon, contentDescription = contentDescription, tint = tint, size = 20.dp)
    }
}
