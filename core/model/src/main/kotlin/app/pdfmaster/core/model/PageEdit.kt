package app.pdfmaster.core.model

import kotlin.math.abs

import kotlinx.serialization.Serializable

/**
 * A rectangle on a page, in PDF points from the page's **top-left** corner.
 *
 * Top-left because that is how the screen, the gesture and the person all think
 * about it; PDF's own bottom-left origin, its MediaBox offset and its /Rotate
 * are handled once, at the moment of writing, and never leak into the model or
 * the UI.
 */
@Serializable
data class EditRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
}

@Serializable
data class EditPoint(val x: Float, val y: Float)

@Serializable
enum class ShapeKind { RECTANGLE, ELLIPSE, LINE, ARROW }

/** Which of the embedded faces a piece of added text is set in. */
@Serializable
enum class EditFont { REGULAR, BOLD, ITALIC, BOLD_ITALIC }

/**
 * One change someone made to a page. Every edit names the page it belongs to,
 * carries its own geometry, and can be serialised — so an edit session survives
 * the app being killed, and can be re-applied to the original file rather than
 * to a file that has already been written once.
 */
@Serializable
sealed interface PageEdit {
    val pageIndex: Int

    /**
     * Identity, so an edit can be selected, moved, resized, retyped or thrown
     * away after it has been made. Without it the list is write-only and every
     * mistake costs an undo.
     */
    val id: String
}

/** A fresh identity for a new edit. */
fun newEditId(): String = java.util.UUID.randomUUID().toString()

/** Text typed onto the page, wrapped to fit [rect]. */
@Serializable
data class TextEdit(
    override val pageIndex: Int,
    override val id: String = newEditId(),
    val rect: EditRect,
    val text: String,
    val sizePt: Float = 12f,
    val colorArgb: Int = 0xFF000000.toInt(),
    val font: EditFont = EditFont.REGULAR,
) : PageEdit

/** A picture placed on the page. [imagePath] is a JPEG in app storage. */
@Serializable
data class ImageEdit(
    override val pageIndex: Int,
    override val id: String = newEditId(),
    val rect: EditRect,
    val imagePath: String,
) : PageEdit

/** A rectangle, ellipse, line or arrow. A null [fillArgb] leaves it hollow. */
@Serializable
data class ShapeEdit(
    override val pageIndex: Int,
    override val id: String = newEditId(),
    val rect: EditRect,
    val kind: ShapeKind,
    val strokeArgb: Int = 0xFF000000.toInt(),
    val fillArgb: Int? = null,
    val strokeWidthPt: Float = 1.5f,
) : PageEdit

/**
 * Clears everything drawn inside [rect] — text, pictures and shapes alike.
 *
 * This is a removal, not a cover-up: the drawing operations are taken out of
 * the page, so nothing stays behind to be selected, searched or recovered.
 */
@Serializable
data class EraseEdit(
    override val pageIndex: Int,
    override val id: String = newEditId(),
    val rect: EditRect,
) : PageEdit

/** A freehand stroke, as the points the finger passed through. */
@Serializable
data class InkEdit(
    override val pageIndex: Int,
    override val id: String = newEditId(),
    val points: List<EditPoint>,
    val colorArgb: Int = 0xFF000000.toInt(),
    val strokeWidthPt: Float = 2f,
) : PageEdit

// ---- geometry the editor works in -------------------------------------------

fun EditRect.contains(point: EditPoint): Boolean =
    point.x >= left && point.x <= right && point.y >= top && point.y <= bottom

fun EditRect.grown(by: Float): EditRect =
    EditRect(left - by, top - by, width + by * 2f, height + by * 2f)

fun EditRect.movedBy(dx: Float, dy: Float): EditRect = copy(left = left + dx, top = top + dy)

/** Scaled about its own top-left, which is the corner the person is holding. */
fun EditRect.scaled(factor: Float): EditRect = copy(width = width * factor, height = height * factor)

/** A corner of a box, as something a finger can take hold of. */
enum class RectCorner {
    TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT;

    /** The corner that stays put while this one is dragged. */
    val opposite: RectCorner
        get() = when (this) {
            TOP_LEFT -> BOTTOM_RIGHT
            TOP_RIGHT -> BOTTOM_LEFT
            BOTTOM_LEFT -> TOP_RIGHT
            BOTTOM_RIGHT -> TOP_LEFT
        }
}

/** Where a given corner of this box is. */
fun EditRect.cornerAt(corner: RectCorner): EditPoint = when (corner) {
    RectCorner.TOP_LEFT -> EditPoint(left, top)
    RectCorner.TOP_RIGHT -> EditPoint(right, top)
    RectCorner.BOTTOM_LEFT -> EditPoint(left, bottom)
    RectCorner.BOTTOM_RIGHT -> EditPoint(right, bottom)
}

/**
 * Drags one corner and leaves the opposite one where it is.
 *
 * Pulled past the far side the box does not invert: it stops at [minSide], so
 * a rectangle dragged too far comes back rather than turning inside out with a
 * negative width that every later calculation would have to guard against.
 */
fun EditRect.withCornerMoved(
    corner: RectCorner,
    dx: Float,
    dy: Float,
    minSide: Float,
): EditRect {
    var newLeft = left
    var newTop = top
    var newRight = right
    var newBottom = bottom

    when (corner) {
        RectCorner.TOP_LEFT -> { newLeft += dx; newTop += dy }
        RectCorner.TOP_RIGHT -> { newRight += dx; newTop += dy }
        RectCorner.BOTTOM_LEFT -> { newLeft += dx; newBottom += dy }
        RectCorner.BOTTOM_RIGHT -> { newRight += dx; newBottom += dy }
    }

    if (newRight - newLeft < minSide) {
        if (corner == RectCorner.TOP_LEFT || corner == RectCorner.BOTTOM_LEFT) {
            newLeft = newRight - minSide
        } else {
            newRight = newLeft + minSide
        }
    }
    if (newBottom - newTop < minSide) {
        if (corner == RectCorner.TOP_LEFT || corner == RectCorner.TOP_RIGHT) {
            newTop = newBottom - minSide
        } else {
            newBottom = newTop + minSide
        }
    }
    return EditRect(newLeft, newTop, newRight - newLeft, newBottom - newTop)
}

/**
 * The same drag for a picture, which keeps its proportions: the corner being
 * held decides the size, the opposite corner stays nailed down.
 */
fun EditRect.withCornerMovedKeepingShape(
    corner: RectCorner,
    dx: Float,
    dy: Float,
    minSide: Float,
): EditRect {
    val ratio = aspect()
    // A corner is dragged diagonally, so take whichever axis moved furthest.
    val outward = when (corner) {
        RectCorner.TOP_LEFT -> if (abs(dx) >= abs(dy * ratio)) -dx else -dy * ratio
        RectCorner.TOP_RIGHT -> if (abs(dx) >= abs(dy * ratio)) dx else -dy * ratio
        RectCorner.BOTTOM_LEFT -> if (abs(dx) >= abs(dy * ratio)) -dx else dy * ratio
        RectCorner.BOTTOM_RIGHT -> if (abs(dx) >= abs(dy * ratio)) dx else dy * ratio
    }
    val newWidth = (width + outward).coerceAtLeast(minSide)
    val newHeight = newWidth / ratio
    val anchor = cornerAt(corner.opposite)
    val newLeft = if (corner == RectCorner.TOP_LEFT || corner == RectCorner.BOTTOM_LEFT) {
        anchor.x - newWidth
    } else {
        anchor.x
    }
    val newTop = if (corner == RectCorner.TOP_LEFT || corner == RectCorner.TOP_RIGHT) {
        anchor.y - newHeight
    } else {
        anchor.y
    }
    return EditRect(newLeft, newTop, newWidth, newHeight)
}

/** Width over height, or 1 when the box has collapsed. */
fun EditRect.aspect(): Float = (width / height).takeIf { it.isFinite() && it > 0f } ?: 1f

/**
 * Keeps a rectangle on the page without changing its shape.
 *
 * A box someone drew can be trimmed on one side to fit. A photograph cannot:
 * trimming its height alone against the bottom edge flattens the picture, and
 * the flattening is permanent, because the next drag starts from the squashed
 * shape. So the whole rectangle shrinks together and what comes back always has
 * the proportions that went in.
 */
fun EditRect.fittedOnPage(pageWidth: Float, pageHeight: Float, minSide: Float): EditRect {
    if (pageWidth <= 0f || pageHeight <= 0f) return this
    val aspect = aspect()
    val minWidth = minOf(minSide, pageWidth, pageHeight * aspect)

    val left = left.coerceIn(0f, (pageWidth - minWidth).coerceAtLeast(0f))
    val top = top.coerceIn(0f, (pageHeight - minWidth / aspect).coerceAtLeast(0f))
    val room = minOf(pageWidth - left, (pageHeight - top) * aspect)
    val width = minOf(width, room).coerceAtLeast(minWidth)
    return EditRect(left = left, top = top, width = width, height = width / aspect)
}

/** What a tap has to land inside to count as touching an edit. */
fun PageEdit.boundsContain(point: EditPoint): Boolean = when (this) {
    is TextEdit -> rect.grown(TOUCH_SLOP_PT).contains(point)
    is ImageEdit -> rect.grown(TOUCH_SLOP_PT).contains(point)
    is ShapeEdit -> rect.grown(TOUCH_SLOP_PT).contains(point)
    is EraseEdit -> rect.grown(TOUCH_SLOP_PT).contains(point)
    is InkEdit -> points.any {
        kotlin.math.abs(it.x - point.x) <= INK_SLOP_PT && kotlin.math.abs(it.y - point.y) <= INK_SLOP_PT
    }
}

private const val TOUCH_SLOP_PT = 4f
private const val INK_SLOP_PT = 10f
