package app.pdfmaster.core.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The blueprint frame: a hairline box with a `+` registration mark centred on
 * each corner. The marks are drawn half outside the bounds exactly as the CSS
 * does, so nothing that wears this modifier may be clipped by an ancestor.
 */
fun Modifier.blueprint(
    borderColor: Color,
    cornerColor: Color = borderColor,
    corners: Boolean = true,
    borderWidth: Dp = 1.dp,
    armLength: Dp = 5.5.dp,
): Modifier = drawWithContent {
    drawContent()
    val stroke = borderWidth.toPx()
    val inset = stroke / 2f
    drawRect(
        color = borderColor,
        topLeft = Offset(inset, inset),
        size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
        style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke),
    )
    if (!corners) return@drawWithContent
    val arm = armLength.toPx()
    val marks = listOf(
        Offset(0f, 0f),
        Offset(size.width, 0f),
        Offset(0f, size.height),
        Offset(size.width, size.height),
    )
    marks.forEach { c ->
        drawLine(cornerColor, Offset(c.x - arm, c.y), Offset(c.x + arm, c.y), strokeWidth = stroke)
        drawLine(cornerColor, Offset(c.x, c.y - arm), Offset(c.x, c.y + arm), strokeWidth = stroke)
    }
}

/** A blueprint object: transparent, square, hairline, registration marks. */
@Composable
fun Blueprint(
    modifier: Modifier = Modifier,
    borderColor: Color = IndustryTheme.colors.divider,
    cornerColor: Color = IndustryTheme.colors.ink(0.55f),
    corners: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier = modifier.blueprint(borderColor, cornerColor, corners), content = content)
}
