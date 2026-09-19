package app.pdfmaster.core.model

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

/** A point in normalised image space: 0f..1f on both axes, origin top-left. */
@Serializable
data class QuadPoint(val x: Float, val y: Float) {
    fun clamped(): QuadPoint = QuadPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))

    /** Whether the point is on the photo at all. */
    val isInsideImage: Boolean get() = x in 0f..1f && y in 0f..1f
}

/**
 * The four corners the user dragged onto the document edges, in normalised
 * image space. Order is fixed — top-left, top-right, bottom-right, bottom-left —
 * and rotation is applied separately, so the corner roles never get shuffled by
 * a rotate. [FULL] means "use the whole image", which is what an untouched page has.
 */
@Serializable
data class CropQuad(
    val topLeft: QuadPoint,
    val topRight: QuadPoint,
    val bottomRight: QuadPoint,
    val bottomLeft: QuadPoint,
) {
    val points: List<QuadPoint> get() = listOf(topLeft, topRight, bottomRight, bottomLeft)

    fun withPoint(index: Int, point: QuadPoint): CropQuad {
        val p = point.clamped()
        return when (index) {
            0 -> copy(topLeft = p)
            1 -> copy(topRight = p)
            2 -> copy(bottomRight = p)
            3 -> copy(bottomLeft = p)
            else -> this
        }
    }

    /**
     * Slide one whole edge along its own normal — the gesture of pushing a
     * document boundary in towards the middle or out towards the frame.
     *
     * [edge] is 0 top, 1 right, 2 bottom, 3 left: the side that starts at corner
     * [edge] and ends at the next one round. Both of its corners move by the same
     * amount, so the edge keeps its angle and the two edges it joins simply
     * lengthen or shorten — a side dragged on a photo taken at an angle stays
     * parallel to the document edge the user already lined it up with.
     *
     * The drag is projected onto the edge normal, so sliding a finger along a
     * line does nothing and only the across-the-line component counts.
     * [aspect] is the width/height of the box the gesture happened in: without it
     * the normal would be computed in normalised space, which is stretched, and
     * the edge would drift sideways on any photo that is not square.
     *
     * A move that would push a corner off the photo, turn the quad inside out or
     * squash it flat is refused whole rather than applied in part: the edge stops
     * against the limit instead of deforming at it.
     */
    fun withEdgeMoved(edge: Int, dx: Float, dy: Float, aspect: Float = 1f): CropQuad {
        if (edge !in 0..3) return this
        val safeAspect = if (aspect.isFinite() && aspect > 0f) aspect else 1f

        val startIndex = edge
        val endIndex = (edge + 1) % 4
        val start = points[startIndex]
        val end = points[endIndex]

        // Work square: x scaled by the aspect ratio, so "perpendicular" here is
        // the same direction the user saw on screen.
        val edgeX = (end.x - start.x) * safeAspect
        val edgeY = end.y - start.y
        val length = sqrt(edgeX * edgeX + edgeY * edgeY)
        if (length < 1e-4f) return this

        // Unit normal, and the component of the drag that lies along it.
        val normalX = -edgeY / length
        val normalY = edgeX / length
        val travel = dx * safeAspect * normalX + dy * normalY
        if (travel == 0f) return this

        val moveX = travel * normalX / safeAspect
        val moveY = travel * normalY
        if (!moveX.isFinite() || !moveY.isFinite()) return this

        val movedStart = QuadPoint(start.x + moveX, start.y + moveY)
        val movedEnd = QuadPoint(end.x + moveX, end.y + moveY)
        if (!movedStart.isInsideImage || !movedEnd.isInsideImage) return this

        val candidate = replacing(startIndex, movedStart).replacing(endIndex, movedEnd)
        return if (candidate.isUsable()) candidate else this
    }

    /** Corners set straight down, with no clamping — used by moves that clamp as a pair. */
    private fun replacing(index: Int, point: QuadPoint): CropQuad = when (index) {
        0 -> copy(topLeft = point)
        1 -> copy(topRight = point)
        2 -> copy(bottomRight = point)
        else -> copy(bottomLeft = point)
    }

    /**
     * True while the quad is still a sane crop: wound the right way round, with
     * no side collapsed. Guards the edge drag from folding the shape in on itself.
     */
    internal fun isUsable(): Boolean {
        val p = points
        var twiceArea = 0f
        for (i in 0..3) {
            val j = (i + 1) % 4
            twiceArea += p[i].x * p[j].y - p[j].x * p[i].y
            val dx = p[j].x - p[i].x
            val dy = p[j].y - p[i].y
            if (sqrt(dx * dx + dy * dy) < MIN_EDGE) return false
        }
        // Positive with y pointing down and corners listed clockwise; negative
        // means the drag turned the quad inside out.
        return twiceArea / 2f >= MIN_AREA
    }

    /**
     * Turn the quad one quarter-turn clockwise, to follow the image underneath it.
     *
     * Two things have to happen together: each corner moves to where it lands in
     * the rotated frame (x,y) → (1-y,x), and the corner *roles* shift round one
     * place, because what was the top-left of the page is now its top-right.
     * Doing only the second — which an earlier version did — left the handles
     * sitting in the wrong places on a rotated photo.
     */
    fun rotatedCw(): CropQuad {
        fun turn(p: QuadPoint) = QuadPoint(1f - p.y, p.x)
        return CropQuad(
            topLeft = turn(bottomLeft),
            topRight = turn(topLeft),
            bottomRight = turn(topRight),
            bottomLeft = turn(bottomRight),
        )
    }

    val isFull: Boolean get() = this == FULL

    companion object {
        /** Shortest a side may get, in normalised image units. */
        private const val MIN_EDGE = 0.04f

        /** Smallest area a crop may cover, as a fraction of the image. */
        private const val MIN_AREA = 0.01f

        val FULL = CropQuad(
            topLeft = QuadPoint(0f, 0f),
            topRight = QuadPoint(1f, 0f),
            bottomRight = QuadPoint(1f, 1f),
            bottomLeft = QuadPoint(0f, 1f),
        )

        /** A slightly inset quad — the starting position for a manual crop. */
        val INSET = CropQuad(
            topLeft = QuadPoint(0.08f, 0.08f),
            topRight = QuadPoint(0.92f, 0.08f),
            bottomRight = QuadPoint(0.92f, 0.92f),
            bottomLeft = QuadPoint(0.08f, 0.92f),
        )
    }
}
