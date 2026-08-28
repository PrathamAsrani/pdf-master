package app.pdfmaster.core.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Brand colours for the mark. The stacked-pages logo carries its own palette
 * from the handoff's logo sheet — ink blue and amber — and is the one place in
 * the app allowed to use them. Everything else takes the Industry tokens.
 */
object MarkColors {
    val inkBlue = Color(0xFF2B3F7D)
    val amber = Color(0xFFF0A323)
    val paper = Color(0xFFFFFFFF)

    /** The underside of the turned-down corner, on a tile and on paper. */
    val foldOnTile = Color(0xFFCFD6E8)
    val foldOnPaper = Color(0xFFDCD6CC)
}

/**
 * The mark: three pages stacked and fanned, the front one with its top-right
 * corner turned down.
 *
 * Two forms, both from the handoff's logo sheet:
 *  - [tiled] true — the app-icon lockup: an ink-blue tile carrying an amber page
 *    and a paper page. Reads on any background, which is why it is the default.
 *  - [tiled] false — the primary lockup's loose fan: ink blue behind, amber in
 *    the middle, paper in front. Used on a dark field where a tile would vanish.
 */
@Composable
fun PdfMasterMark(
    size: Dp,
    modifier: Modifier = Modifier,
    tiled: Boolean = true,
) {
    Canvas(modifier = modifier.size(size)) {
        if (tiled) drawTiledMark() else drawFannedMark()
    }
}

/** The app-icon form: tile, amber page, folded paper page. */
private fun DrawScope.drawTiledMark() {
    val s = size.minDimension

    drawRoundRect(
        color = MarkColors.inkBlue,
        size = Size(s, s),
        cornerRadius = CornerRadius(s * 0.23f),
    )

    // Amber page, peeking out from behind and tipped the other way.
    val amberW = s * 0.479f
    val amberH = s * 0.604f
    rotate(degrees = 6f, pivot = Offset(s * 0.271f + amberW / 2f, s * 0.229f + amberH / 2f)) {
        drawRoundRect(
            color = MarkColors.amber,
            topLeft = Offset(s * 0.271f, s * 0.229f),
            size = Size(amberW, amberH),
            cornerRadius = CornerRadius(s * 0.0625f),
        )
    }

    drawFoldedPage(
        x = s * 0.208f,
        y = s * 0.1875f,
        w = amberW,
        h = amberH,
        radius = s * 0.0625f,
        foldColor = MarkColors.foldOnTile,
    )
}

/** The primary lockup: three loose pages, no tile. */
private fun DrawScope.drawFannedMark() {
    val s = size.minDimension
    val pageW = s * 0.719f
    val pageH = s * 0.836f
    val radius = s * 0.094f

    rotate(degrees = -9f, pivot = Offset(s * 0.156f + pageW / 2f, s * 0.115f + pageH / 2f)) {
        drawRoundRect(
            color = MarkColors.inkBlue,
            topLeft = Offset(s * 0.156f, s * 0.115f),
            size = Size(pageW, pageH),
            cornerRadius = CornerRadius(radius),
        )
    }

    rotate(degrees = 5f, pivot = Offset(s * 0.219f + pageW / 2f, s * 0.077f + pageH / 2f)) {
        drawRoundRect(
            color = MarkColors.amber,
            topLeft = Offset(s * 0.219f, s * 0.077f),
            size = Size(pageW, pageH),
            cornerRadius = CornerRadius(radius),
        )
    }

    drawFoldedPage(
        x = s * 0.135f,
        y = s * 0.029f,
        w = pageW,
        h = pageH,
        radius = radius,
        foldColor = MarkColors.foldOnPaper,
    )
}

/**
 * A page whose top-right corner is turned down: the silhouette is cut at 68%
 * across and 26% down, and the triangle left behind is drawn as the shaded
 * underside of the fold.
 */
private fun DrawScope.drawFoldedPage(
    x: Float,
    y: Float,
    w: Float,
    h: Float,
    radius: Float,
    foldColor: Color,
) {
    val foldX = x + w * 0.68f
    val foldY = y + h * 0.26f

    val page = Path().apply {
        moveTo(x + radius, y)
        lineTo(foldX, y)
        lineTo(x + w, foldY)
        lineTo(x + w, y + h - radius)
        quadraticTo(x + w, y + h, x + w - radius, y + h)
        lineTo(x + radius, y + h)
        quadraticTo(x, y + h, x, y + h - radius)
        lineTo(x, y + radius)
        quadraticTo(x, y, x + radius, y)
        close()
    }
    drawPath(page, MarkColors.paper)

    val fold = Path().apply {
        moveTo(foldX, y)
        lineTo(x + w, foldY)
        lineTo(foldX, foldY)
        close()
    }
    drawPath(fold, foldColor)
}

/** Mark plus wordmark, the primary lockup. */
@Composable
fun PdfMasterLockup(
    modifier: Modifier = Modifier,
    markSize: Dp = 30.dp,
    tiled: Boolean = true,
    textColor: Color = IndustryTheme.colors.text,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PdfMasterMark(size = markSize, tiled = tiled)
        Text(
            text = "PDF MASTER",
            style = IndustryTheme.type.wordmark,
            color = textColor,
        )
    }
}
