package app.pdfmaster.feature.sheet

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pdfmaster.core.model.Cell
import app.pdfmaster.core.model.CellRange
import app.pdfmaster.core.model.HorizontalAlign
import app.pdfmaster.core.model.VerticalAlign
import app.pdfmaster.core.model.Worksheet
import app.pdfmaster.core.design.IndustryTheme
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** How far the grid is scrolled (content dp past the frozen panes) and zoomed. */
internal class SheetViewport {
    val x = Animatable(0f)
    val y = Animatable(0f)
    val zoom = Animatable(1f)
}

/**
 * The sheet, drawn on one canvas.
 *
 * Drawn rather than composed because a spreadsheet is a grid of thousands of
 * cells, of which a screenful is ever visible: the canvas visits only those,
 * which is how x-spreadsheet, Luckysheet and Univer render too. A lazy list of
 * rows cannot freeze columns, merge across rows or let text run on into empty
 * neighbours, and all three are what make a sheet read like itself.
 *
 * The sheet is white paper in both themes, with the author's colours as they
 * chose them; the headers around it are the app's chrome and follow the theme.
 */
@Composable
internal fun SheetGrid(
    sheet: Worksheet,
    selected: CellRef?,
    onSelect: (CellRef?) -> Unit,
    viewport: SheetViewport,
    modifier: Modifier = Modifier,
) {
    val geometry = remember(sheet) { SheetGeometry(sheet) }
    val measurer = rememberTextMeasurer(cacheSize = 1024)
    val scope = rememberCoroutineScope()
    val chrome = GridChrome(
        header = IndustryTheme.colors.surface,
        headerText = IndustryTheme.colors.neutral700,
        headerLine = IndustryTheme.colors.divider,
        selectedHeader = IndustryTheme.colors.accent200,
        selection = IndustryTheme.colors.accent,
    )

    // Excel column widths are counted in digits of Calibri 11, 7 px wide at
    // 96 dpi. This device's font is wider, so without this every column that
    // fits in Excel would cut its text off here.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val typeScale = remember(measurer, density) {
        val probeDp = DEFAULT_FONT_PT * 4f / 3f
        val digits = measurer.measure("0000000000", TextStyle(fontSize = with(density) { probeDp.dp.toSp() }))
        val digitDp = digits.size.width / 10f / density.density
        (CALIBRI_DIGIT_DP / digitDp).coerceIn(0.6f, 1f)
    }

    LaunchedEffect(sheet) {
        viewport.x.snapTo(0f)
        viewport.y.snapTo(0f)
    }

    Canvas(
        modifier = modifier.pointerInput(geometry) {
            val tracker = VelocityTracker()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                scope.launch { viewport.x.stop(); viewport.y.stop() }
                tracker.resetTracking()
                tracker.addPosition(down.uptimeMillis, down.position)
                var moved = 0f
                var multiTouch = false
                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break
                    if (pressed.size > 1) multiTouch = true
                    val zoomChange = event.calculateZoom()
                    val pan = event.calculatePan()
                    moved += abs(pan.x) + abs(pan.y)
                    val metrics = metrics(size.width.toFloat(), size.height.toFloat(), geometry, viewport.zoom.value, this)
                    scope.launch {
                        if (zoomChange != 1f) {
                            val newZoom = (viewport.zoom.value * zoomChange).coerceIn(MIN_ZOOM, MAX_ZOOM)
                            // Zoom about the fingers: the content under them stays under them.
                            val centroid = event.calculateCentroid()
                            val before = metrics.scale
                            val after = metrics.scale / viewport.zoom.value * newZoom
                            val cx = (centroid.x - metrics.headerWidth) / before
                            val cy = (centroid.y - metrics.headerHeight) / before
                            viewport.zoom.snapTo(newZoom)
                            viewport.x.snapTo(viewport.x.value + cx - cx * before / after)
                            viewport.y.snapTo(viewport.y.value + cy - cy * before / after)
                        }
                        val m = metrics(size.width.toFloat(), size.height.toFloat(), geometry, viewport.zoom.value, this@pointerInput)
                        viewport.x.snapTo((viewport.x.value - pan.x / m.scale).coerceIn(0f, m.maxX))
                        viewport.y.snapTo((viewport.y.value - pan.y / m.scale).coerceIn(0f, m.maxY))
                    }
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                    pressed.firstOrNull()?.let { tracker.addPosition(it.uptimeMillis, it.position) }
                }
                val metrics = metrics(size.width.toFloat(), size.height.toFloat(), geometry, viewport.zoom.value, this)
                if (!multiTouch && moved < viewConfiguration.touchSlop) {
                    onSelect(hit(down.position, metrics, geometry, viewport))
                } else if (!multiTouch) {
                    val velocity = tracker.calculateVelocity()
                    scope.launch {
                        viewport.x.updateBounds(0f, metrics.maxX)
                        viewport.x.animateDecay(-velocity.x / metrics.scale, exponentialDecay())
                    }
                    scope.launch {
                        viewport.y.updateBounds(0f, metrics.maxY)
                        viewport.y.animateDecay(-velocity.y / metrics.scale, exponentialDecay())
                    }
                }
            }
        },
    ) {
        val m = metrics(size.width, size.height, geometry, viewport.zoom.value, this, typeScale)
        drawSheet(sheet, geometry, m, viewport.x.value.coerceIn(0f, m.maxX), viewport.y.value.coerceIn(0f, m.maxY), selected, measurer, chrome)
    }
}

internal data class GridChrome(
    val header: Color,
    val headerText: Color,
    val headerLine: Color,
    val selectedHeader: Color,
    val selection: Color,
)

/** Pixel sizes for one frame: header strips, the content scale, how far it can scroll. */
private class Metrics(
    val scale: Float,
    val headerWidth: Float,
    val headerHeight: Float,
    val maxX: Float,
    val maxY: Float,
    val density: Float,
    /** Shrinks this device's type so a digit is as wide as Calibri's, the unit column widths are in. */
    val typeScale: Float,
)

private fun metrics(width: Float, height: Float, g: SheetGeometry, zoom: Float, density: Density, typeScale: Float = 1f): Metrics {
    val d = density.density
    val scale = d * zoom
    val digits = g.rowCount.coerceAtLeast(1).toString().length
    val headerWidth = (HEADER_PAD_DP * 2 + digits * HEADER_DIGIT_DP) * d
    val headerHeight = HEADER_HEIGHT_DP * d
    val viewW = (width - headerWidth) / scale
    val viewH = (height - headerHeight) / scale
    return Metrics(
        scale = scale,
        headerWidth = headerWidth,
        headerHeight = headerHeight,
        maxX = (g.width - viewW).coerceAtLeast(0f),
        maxY = (g.height - viewH).coerceAtLeast(0f),
        density = d,
        typeScale = typeScale,
    )
}

/** The cell under a screen point, accounting for frozen panes and merges. */
private fun hit(p: Offset, m: Metrics, g: SheetGeometry, viewport: SheetViewport): CellRef? {
    if (p.x < m.headerWidth || p.y < m.headerHeight || g.rowCount == 0 || g.columnCount == 0) return null
    val frozenW = g.columnLeft(g.frozenColumns)
    val frozenH = g.rowTop(g.frozenRows)
    var cx = (p.x - m.headerWidth) / m.scale
    var cy = (p.y - m.headerHeight) / m.scale
    if (cx >= frozenW) cx += viewport.x.value
    if (cy >= frozenH) cy += viewport.y.value
    if (cx > g.width || cy > g.height) return null
    val row = g.rowAt(cy)
    val column = g.columnAt(cx)
    val merge = g.mergeCovering(row, column)
    return if (merge != null) CellRef(merge.firstRow, merge.firstColumn) else CellRef(row, column)
}

private fun DrawScope.drawSheet(
    sheet: Worksheet,
    g: SheetGeometry,
    m: Metrics,
    scrollX: Float,
    scrollY: Float,
    selected: CellRef?,
    measurer: TextMeasurer,
    chrome: GridChrome,
) {
    drawRect(PAPER)
    val fr = g.frozenRows
    val fc = g.frozenColumns
    val frozenW = g.columnLeft(fc)
    val frozenH = g.rowTop(fr)
    val viewW = (size.width - m.headerWidth) / m.scale
    val viewH = (size.height - m.headerHeight) / m.scale

    // Each pane: which rows and columns, and how far each axis is scrolled.
    fun pane(rows: IntRange, columns: IntRange, sx: Float, sy: Float, left: Float, top: Float, right: Float, bottom: Float) {
        if (rows.isEmpty() || columns.isEmpty() || right <= left || bottom <= top) return
        clipRect(left, top, right, bottom) {
            drawPane(sheet, g, m, rows, columns, sx, sy, measurer)
        }
    }
    val bodyRows = visible(g::rowAt, frozenH + scrollY, frozenH + scrollY + (viewH - frozenH), fr, g.rowCount)
    val bodyCols = visible(g::columnAt, frozenW + scrollX, frozenW + scrollX + (viewW - frozenW), fc, g.columnCount)
    val left = m.headerWidth + frozenW * m.scale
    val top = m.headerHeight + frozenH * m.scale
    pane(bodyRows, bodyCols, scrollX, scrollY, left, top, size.width, size.height)
    pane(0 until fr, bodyCols, scrollX, 0f, left, m.headerHeight, size.width, top)
    pane(bodyRows, 0 until fc, 0f, scrollY, m.headerWidth, top, left, size.height)
    pane(0 until fr, 0 until fc, 0f, 0f, m.headerWidth, m.headerHeight, left, top)

    // The edge of the frozen panes, as Excel draws it.
    if (fc > 0) drawLine(FREEZE_LINE, Offset(left, m.headerHeight), Offset(left, size.height), 1.5f * m.density)
    if (fr > 0) drawLine(FREEZE_LINE, Offset(m.headerWidth, top), Offset(size.width, top), 1.5f * m.density)

    selected?.let { drawSelection(it, g, m, scrollX, scrollY, chrome) }
    drawHeaders(g, m, scrollX, scrollY, bodyRows, bodyCols, selected, measurer, chrome)
}

/** Rows (or columns) from [from] to [to] in content units, never above the frozen ones. */
private fun visible(at: (Float) -> Int, from: Float, to: Float, frozen: Int, count: Int): IntRange {
    if (count == 0 || frozen >= count) return IntRange.EMPTY
    return maxOf(frozen, at(from))..minOf(count - 1, at(to))
}

private fun DrawScope.drawPane(
    sheet: Worksheet,
    g: SheetGeometry,
    m: Metrics,
    rows: IntRange,
    columns: IntRange,
    sx: Float,
    sy: Float,
    measurer: TextMeasurer,
) {
    val fr = g.frozenRows
    val fc = g.frozenColumns
    // One offset per pane: the frozen panes pass zero, so everything in a pane
    // — a merge reaching across the freeze line included — moves together.
    fun x(column: Int) = m.headerWidth + (g.columnLeft(column) - sx) * m.scale
    fun y(row: Int) = m.headerHeight + (g.rowTop(row) - sy) * m.scale
    val layout = sheet.layout

    // Fills first, so gridlines, borders and text sit on top of them.
    for (r in rows) for (c in columns) {
        if (g.mergeCovering(r, c) != null) continue
        val cell = sheet.rows.getOrNull(r)?.getOrNull(c) ?: continue
        val fill = cell.style.fillColor ?: continue
        val span = g.mergeAnchoredAt(r, c) ?: CellRange(r, c, r, c)
        drawRect(color(fill), Offset(x(span.firstColumn), y(span.firstRow)), Size(x(span.lastColumn + 1) - x(span.firstColumn), y(span.lastRow + 1) - y(span.firstRow)))
    }
    // Merged areas whose anchor is off this pane still need their fill.
    for (merge in g.merges) {
        if (merge.firstRow in rows && merge.firstColumn in columns) continue
        if (merge.lastRow < rows.first || merge.firstRow > rows.last || merge.lastColumn < columns.first || merge.firstColumn > columns.last) continue
        val fill = sheet.rows.getOrNull(merge.firstRow)?.getOrNull(merge.firstColumn)?.style?.fillColor ?: continue
        drawRect(color(fill), Offset(x(merge.firstColumn), y(merge.firstRow)), Size(x(merge.lastColumn + 1) - x(merge.firstColumn), y(merge.lastRow + 1) - y(merge.firstRow)))
    }

    // Each visible row's text and how far it runs on, worked out once and used
    // twice: to leave out the gridlines it runs over, and to draw it.
    val textColumns = maxOf(0, columns.first - SPILL_LOOK)..minOf(g.columnCount - 1, columns.last + SPILL_LOOK)
    val spans = rows.associateWith { r -> rowSpans(sheet, g, r, textColumns, columns) }

    if (layout.showGridLines) {
        val stroke = 1f
        for (r in rows) {
            val yy = y(r + 1)
            for (c in columns) {
                // No line through the inside of a merge.
                if (g.mergeCovering(r, c)?.let { r < it.lastRow } == true) continue
                if (g.mergeAnchoredAt(r, c)?.let { it.lastRow > r } == true) continue
                drawLine(GRID, Offset(x(c), yy), Offset(x(c + 1), yy), stroke)
            }
        }
        for (r in rows) {
            val runsOver = spans.getValue(r).flatMap { (_, span) -> span.first until span.last }.toHashSet()
            for (c in columns) {
                val merge = g.mergeAnchoredAt(r, c) ?: g.mergeCovering(r, c)
                if (merge != null && c < merge.lastColumn) continue
                if (c in runsOver) continue
                drawLine(GRID, Offset(x(c + 1), y(r)), Offset(x(c + 1), y(r + 1)), stroke)
            }
        }
    }

    // Borders the author drew.
    for (r in rows) for (c in columns) {
        val style = sheet.rows.getOrNull(r)?.getOrNull(c)?.style ?: continue
        val l = x(c); val t = y(r); val rr = x(c + 1); val b = y(r + 1)
        val w = 1f * m.density
        style.borderTop?.let { drawLine(color(it), Offset(l, t), Offset(rr, t), w) }
        style.borderBottom?.let { drawLine(color(it), Offset(l, b), Offset(rr, b), w) }
        style.borderLeft?.let { drawLine(color(it), Offset(l, t), Offset(l, b), w) }
        style.borderRight?.let { drawLine(color(it), Offset(rr, t), Offset(rr, b), w) }
    }

    for (r in rows) {
        val row = sheet.rows.getOrNull(r) ?: continue
        for ((c, span) in spans.getValue(r)) {
            val lastRow = g.mergeAnchoredAt(r, c)?.lastRow ?: r
            drawCellText(row[c], x(c), x(c + 1), x(span.first), x(span.last + 1), y(r), y(lastRow + 1), m, measurer)
        }
    }
}

/**
 * The cells of row [r] with text that reaches [columns], each with the columns
 * it may use: its merge, or the empty neighbours it runs on over. A cell
 * scrolled just off the pane can still run into it, hence [lookAround].
 */
private fun rowSpans(sheet: Worksheet, g: SheetGeometry, r: Int, lookAround: IntRange, columns: IntRange): List<Pair<Int, IntRange>> {
    val row = sheet.rows.getOrNull(r) ?: return emptyList()
    val fc = g.frozenColumns
    val frozenPane = columns.first < fc
    val merged = { col: Int -> g.mergeAnchoredAt(r, col) != null || g.mergeCovering(r, col) != null }
    val out = mutableListOf<Pair<Int, IntRange>>()
    // A merge anchored far to the left can still reach this pane, however far
    // it is scrolled, so its anchor is visited even outside the look-around.
    val anchors = g.merges.filter { it.firstRow == r && it.lastColumn >= columns.first && it.firstColumn <= columns.last }
        .map { it.firstColumn }
    for (c in (lookAround + anchors).distinct().sorted()) {
        if (g.mergeCovering(r, c) != null) continue
        val cell = row.getOrNull(c) ?: continue
        if (cell.text.isEmpty()) continue
        val merge = g.mergeAnchoredAt(r, c)
        // A cell belongs to its own pane — unless it is a merge that crosses the
        // freeze line, which is drawn in both and clipped by each.
        val crosses = merge != null && merge.firstColumn < fc && merge.lastColumn >= fc
        if ((c < fc) != frozenPane && !crosses) continue
        val span = merge?.let { it.firstColumn..it.lastColumn }
            ?: CellPresentation.spill(row, c, g.columnCount, merged)
                // Text never runs across the edge of a frozen pane.
                .let { s -> if (c < fc) s.first..minOf(s.last, fc - 1) else maxOf(s.first, fc)..s.last }
        if (span.last < columns.first || span.first > columns.last) continue
        out += c to span
    }
    return out
}

private fun DrawScope.drawCellText(
    cell: Cell,
    cellLeft: Float,
    cellRight: Float,
    spanLeft: Float,
    spanRight: Float,
    top: Float,
    bottom: Float,
    m: Metrics,
    measurer: TextMeasurer,
) {
    val pad = CELL_PAD_DP * m.scale
    val style = cell.style
    val sizeDp = (if (style.sizePt > 0f) style.sizePt else DEFAULT_FONT_PT) * 4f / 3f * m.typeScale
    val fontPx = sizeDp * m.scale
    if (fontPx < MIN_READABLE_PX) return // Too small to read: draw nothing rather than noise.
    val textStyle = TextStyle(
        fontSize = (fontPx / (m.density * fontScale)).sp,
        fontWeight = if (cell.bold) FontWeight.Bold else FontWeight.Normal,
        fontStyle = if (style.italic) FontStyle.Italic else FontStyle.Normal,
        textDecoration = when {
            style.underline && style.strike -> TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
            style.underline -> TextDecoration.Underline
            style.strike -> TextDecoration.LineThrough
            else -> null
        },
    )
    val ink = style.textColor?.let(::color) ?: PAPER_INK
    val numeric = CellPresentation.isNumeric(cell)
    val merged = spanRight - spanLeft > cellRight - cellLeft + 0.5f && style.wrap.not() && !numeric
    val boxLeft = if (merged) spanLeft else cellLeft
    val boxRight = if (merged) spanRight else cellRight
    val available = (boxRight - boxLeft - pad * 2).coerceAtLeast(1f)
    val wrap = style.wrap
    var layout = measurer.measure(
        cell.text,
        textStyle,
        overflow = TextOverflow.Clip,
        softWrap = wrap,
        maxLines = if (wrap) Int.MAX_VALUE else 1,
        constraints = if (wrap) Constraints(maxWidth = ceil(available).toInt()) else Constraints(),
    )
    if (numeric && !wrap && layout.size.width > available) {
        val hash = measurer.measure("#", textStyle).size.width.coerceAtLeast(1)
        layout = measurer.measure(CellPresentation.fitNumber(cell.text, false, floor(available / hash).toInt()), textStyle)
    }
    val align = CellPresentation.alignment(cell)
    val x = when (align) {
        HorizontalAlign.RIGHT -> boxRight - pad - layout.size.width
        HorizontalAlign.CENTER -> boxLeft + (boxRight - boxLeft - layout.size.width) / 2f
        else -> boxLeft + pad
    }
    val y = when (style.vertical) {
        VerticalAlign.TOP -> top + pad / 2
        VerticalAlign.CENTER -> top + (bottom - top - layout.size.height) / 2f
        VerticalAlign.BOTTOM -> bottom - pad / 2 - layout.size.height
    }
    clipRect(boxLeft, top, boxRight, bottom) {
        drawText(layout, color = ink, topLeft = Offset(x, y))
    }
}

private fun DrawScope.drawSelection(sel: CellRef, g: SheetGeometry, m: Metrics, sx: Float, sy: Float, chrome: GridChrome) {
    if (sel.row >= g.rowCount || sel.column >= g.columnCount) return
    val span = g.mergeAnchoredAt(sel.row, sel.column) ?: CellRange(sel.row, sel.column, sel.row, sel.column)
    // Both edges take the scroll of the pane the cell starts in.
    val scrollX = if (span.firstColumn < g.frozenColumns) 0f else sx
    val scrollY = if (span.firstRow < g.frozenRows) 0f else sy
    fun x(c: Int) = m.headerWidth + (g.columnLeft(c) - scrollX) * m.scale
    fun y(r: Int) = m.headerHeight + (g.rowTop(r) - scrollY) * m.scale
    clipRect(m.headerWidth, m.headerHeight, size.width, size.height) {
        drawRect(
            chrome.selection,
            Offset(x(span.firstColumn), y(span.firstRow)),
            Size(x(span.lastColumn + 1) - x(span.firstColumn), y(span.lastRow + 1) - y(span.firstRow)),
            style = Stroke(width = 2f * m.density),
        )
    }
}

private fun DrawScope.drawHeaders(
    g: SheetGeometry,
    m: Metrics,
    sx: Float,
    sy: Float,
    bodyRows: IntRange,
    bodyCols: IntRange,
    selected: CellRef?,
    measurer: TextMeasurer,
    chrome: GridChrome,
) {
    // Letters and numbers shrink with the sheet when zoomed out — down to a
    // size that can still be read — so short rows keep their numbers.
    val zoom = m.scale / m.density
    val labelStyle = TextStyle(fontSize = (HEADER_TEXT_DP * zoom.coerceIn(MIN_HEADER_ZOOM, 1f) / fontScale).sp)

    drawRect(chrome.header, Offset.Zero, Size(size.width, m.headerHeight))
    drawRect(chrome.header, Offset.Zero, Size(m.headerWidth, size.height))

    // Frozen and scrolling headers are clipped apart, like the panes below
    // them, so a scrolled letter never draws over a frozen one.
    // The freeze edge never scrolls: it is where the frozen panes end.
    val frozenEdgeX = m.headerWidth + g.columnLeft(g.frozenColumns) * m.scale
    val frozenEdgeY = m.headerHeight + g.rowTop(g.frozenRows) * m.scale
    // Each strip has one scroll offset for all its edges: a frozen column's
    // right edge is the next column's left, and must not scroll with it.
    fun columnHeaders(columns: Iterable<Int>, from: Float, to: Float, scroll: Float) = clipRect(from, 0f, to, m.headerHeight) {
        fun x(c: Int) = m.headerWidth + (g.columnLeft(c) - scroll) * m.scale
        for (c in columns) {
            val l = x(c); val r = x(c + 1)
            if (r - l < 1f) continue
            if (selected?.column == c) drawRect(chrome.selectedHeader, Offset(l, 0f), Size(r - l, m.headerHeight))
            val label = measurer.measure(SheetGeometry.columnName(c), labelStyle)
            if (label.size.width < r - l) {
                drawText(label, chrome.headerText, Offset(l + (r - l - label.size.width) / 2, (m.headerHeight - label.size.height) / 2))
            }
            drawLine(chrome.headerLine, Offset(r, 0f), Offset(r, m.headerHeight), 1f)
        }
    }
    fun rowHeaders(rows: Iterable<Int>, from: Float, to: Float, scroll: Float) = clipRect(0f, from, m.headerWidth, to) {
        fun y(r: Int) = m.headerHeight + (g.rowTop(r) - scroll) * m.scale
        for (r in rows) {
            val t = y(r); val b = y(r + 1)
            if (b - t < 1f) continue
            if (selected?.row == r) drawRect(chrome.selectedHeader, Offset(0f, t), Size(m.headerWidth, b - t))
            val label = measurer.measure((r + 1).toString(), labelStyle)
            if (label.size.height < b - t + 2) {
                drawText(label, chrome.headerText, Offset((m.headerWidth - label.size.width) / 2, t + (b - t - label.size.height) / 2))
            }
            drawLine(chrome.headerLine, Offset(0f, b), Offset(m.headerWidth, b), 1f)
        }
    }
    columnHeaders(0 until minOf(g.frozenColumns, g.columnCount), m.headerWidth, frozenEdgeX, 0f)
    columnHeaders(bodyCols, frozenEdgeX, size.width, sx)
    rowHeaders(0 until minOf(g.frozenRows, g.rowCount), m.headerHeight, frozenEdgeY, 0f)
    rowHeaders(bodyRows, frozenEdgeY, size.height, sy)
    drawLine(chrome.headerLine, Offset(0f, m.headerHeight), Offset(size.width, m.headerHeight), 1f)
    drawLine(chrome.headerLine, Offset(m.headerWidth, 0f), Offset(m.headerWidth, size.height), 1f)
}

private fun color(rgb: Int) = Color(0xFF000000.toInt() or rgb)

/** Paper is white in both themes, because the sheet's own colours were chosen against white. */
private val PAPER = Color(0xFFFFFFFF)
private val PAPER_INK = Color(0xFF16181C)
private val GRID = Color(0xFFDADCE0)
private val FREEZE_LINE = Color(0xFFA9B4C4)

private const val DEFAULT_FONT_PT = 11f
private const val CALIBRI_DIGIT_DP = 7f
private const val CELL_PAD_DP = 3f
private const val HEADER_HEIGHT_DP = 24f
private const val HEADER_DIGIT_DP = 8f
private const val HEADER_PAD_DP = 8f
private const val HEADER_TEXT_DP = 11f
private const val MIN_HEADER_ZOOM = 0.6f
private const val MIN_READABLE_PX = 4f
private const val SPILL_LOOK = 20
internal const val MIN_ZOOM = 0.35f
internal const val MAX_ZOOM = 4f
