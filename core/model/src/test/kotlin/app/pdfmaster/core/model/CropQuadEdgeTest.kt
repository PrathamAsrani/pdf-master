package app.pdfmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Dragging a whole side of the crop box, which is the gesture that competes with
 * lining up two corners by hand. What has to hold: the side keeps its angle, a
 * drag along the line does nothing, and no drag can fold the box in on itself.
 */
class CropQuadEdgeTest {

    private val square = CropQuad.INSET

    @Test
    fun `dragging the top edge down moves both of its corners and nothing else`() {
        val moved = square.withEdgeMoved(edge = 0, dx = 0f, dy = 0.1f, aspect = 1f)

        assertEquals(square.topLeft.y + 0.1f, moved.topLeft.y, 1e-4f)
        assertEquals(square.topRight.y + 0.1f, moved.topRight.y, 1e-4f)
        assertEquals(square.topLeft.x, moved.topLeft.x, 1e-4f)
        assertEquals(square.topRight.x, moved.topRight.x, 1e-4f)
        assertEquals(square.bottomLeft, moved.bottomLeft)
        assertEquals(square.bottomRight, moved.bottomRight)
    }

    @Test
    fun `every side moves in towards the middle and back out again`() {
        for (edge in 0..3) {
            // Towards the centre for each side in turn: top down, right left,
            // bottom up, left right.
            val inward = when (edge) {
                0 -> 0f to 0.05f
                1 -> -0.05f to 0f
                2 -> 0f to -0.05f
                else -> 0.05f to 0f
            }
            val pulled = square.withEdgeMoved(edge, inward.first, inward.second)
            assertNotEquals("edge $edge did not move", square, pulled)

            val pushedBack = pulled.withEdgeMoved(edge, -inward.first, -inward.second)
            pushedBack.points.forEachIndexed { index, point ->
                assertEquals(square.points[index].x, point.x, 1e-4f)
                assertEquals(square.points[index].y, point.y, 1e-4f)
            }
        }
    }

    @Test
    fun `sliding along a line does nothing`() {
        // The top edge is horizontal, so a purely horizontal drag has no
        // component across it.
        assertEquals(square, square.withEdgeMoved(edge = 0, dx = 0.2f, dy = 0f))
    }

    @Test
    fun `only the across-the-line part of a diagonal drag counts`() {
        val diagonal = square.withEdgeMoved(edge = 0, dx = 0.3f, dy = 0.1f, aspect = 1f)
        val straight = square.withEdgeMoved(edge = 0, dx = 0f, dy = 0.1f, aspect = 1f)
        assertEquals(straight, diagonal)
    }

    @Test
    fun `a slanted edge keeps its angle`() {
        val slanted = CropQuad(
            topLeft = QuadPoint(0.1f, 0.2f),
            topRight = QuadPoint(0.9f, 0.1f),
            bottomRight = QuadPoint(0.9f, 0.9f),
            bottomLeft = QuadPoint(0.1f, 0.9f),
        )
        val moved = slanted.withEdgeMoved(edge = 0, dx = 0.02f, dy = 0.08f, aspect = 1f)

        val before = slanted.topRight.y - slanted.topLeft.y
        val after = moved.topRight.y - moved.topLeft.y
        assertEquals("the side tilted", before, after, 1e-4f)
        assertEquals(
            "the side changed length",
            slanted.topRight.x - slanted.topLeft.x,
            moved.topRight.x - moved.topLeft.x,
            1e-4f,
        )
    }

    @Test
    fun `an edge stops at the frame instead of deforming against it`() {
        val moved = square.withEdgeMoved(edge = 0, dx = 0f, dy = -0.5f, aspect = 1f)
        // Refused whole: half the side cannot be off the photo while half stays on.
        assertEquals(square, moved)
    }

    @Test
    fun `an edge cannot be pushed through the opposite one`() {
        val moved = square.withEdgeMoved(edge = 0, dx = 0f, dy = 0.9f, aspect = 1f)
        assertEquals(square, moved)
        assertTrue(square.withEdgeMoved(edge = 0, dx = 0f, dy = 0.9f).isUsable())
    }

    @Test
    fun `the normal is measured on screen, not in stretched normalised space`() {
        // A tall photo: the left edge is vertical, so a horizontal drag should
        // move it by exactly the drag, whatever the box's shape.
        val moved = square.withEdgeMoved(edge = 3, dx = 0.05f, dy = 0f, aspect = 0.5f)
        assertEquals(square.topLeft.x + 0.05f, moved.topLeft.x, 1e-4f)
        assertEquals(square.bottomLeft.x + 0.05f, moved.bottomLeft.x, 1e-4f)
        assertEquals(square.topLeft.y, moved.topLeft.y, 1e-4f)
    }

    @Test
    fun `an index that is not a side is ignored`() {
        assertEquals(square, square.withEdgeMoved(edge = 4, dx = 0f, dy = 0.1f))
        assertEquals(square, square.withEdgeMoved(edge = -1, dx = 0f, dy = 0.1f))
    }
}
