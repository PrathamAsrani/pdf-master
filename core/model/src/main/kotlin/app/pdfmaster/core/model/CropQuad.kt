package app.pdfmaster.core.model

import kotlinx.serialization.Serializable

/** A point in normalised image space: 0f..1f on both axes, origin top-left. */
@Serializable
data class QuadPoint(val x: Float, val y: Float) {
    fun clamped(): QuadPoint = QuadPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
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
