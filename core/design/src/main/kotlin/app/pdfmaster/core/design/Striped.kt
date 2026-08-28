package app.pdfmaster.core.design

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect

/**
 * The 135° stripe fill that stands in for a page image everywhere in the
 * handoff. It is the placeholder of last resort: if a real page bitmap exists,
 * draw the bitmap instead.
 */
fun Modifier.stripes(
    color: Color,
    stripeWidthPx: Float = 5f,
    gapPx: Float = 5f,
): Modifier = drawBehind {
    // The diagonals run past the box on both sides by design; clip so a tile's
    // fill never bleeds over its neighbours.
    clipRect {
        val step = stripeWidthPx + gapPx
        val span = size.width + size.height
        var x = -size.height
        while (x < span) {
            drawLine(
                color = color,
                start = Offset(x, size.height),
                end = Offset(x + size.height, 0f),
                strokeWidth = stripeWidthPx,
            )
            x += step
        }
    }
}
