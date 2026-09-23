package app.pdfmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The arithmetic behind selecting, moving and resizing an edit. It is small,
 * and it is what decides whether a finger lands on the thing under it.
 */
class PageEditGeometryTest {

    private val rect = EditRect(left = 100f, top = 50f, width = 200f, height = 40f)

    @Test
    fun `a rectangle knows what is inside it`() {
        assertTrue(rect.contains(EditPoint(150f, 70f)))
        assertTrue("edges count as inside", rect.contains(EditPoint(100f, 50f)))
        assertTrue(rect.contains(EditPoint(300f, 90f)))
        assertFalse(rect.contains(EditPoint(99f, 70f)))
        assertFalse(rect.contains(EditPoint(150f, 91f)))
    }

    @Test
    fun `growing a rectangle keeps it centred on the same place`() {
        val grown = rect.grown(5f)
        assertEquals(95f, grown.left, 0.01f)
        assertEquals(45f, grown.top, 0.01f)
        assertEquals(210f, grown.width, 0.01f)
        assertEquals(50f, grown.height, 0.01f)
    }

    @Test
    fun `moving changes where it is and not how big it is`() {
        val moved = rect.movedBy(-30f, 12f)
        assertEquals(70f, moved.left, 0.01f)
        assertEquals(62f, moved.top, 0.01f)
        assertEquals(rect.width, moved.width, 0.01f)
        assertEquals(rect.height, moved.height, 0.01f)
    }

    @Test
    fun `scaling grows from the corner the finger is holding`() {
        val bigger = rect.scaled(1.5f)
        assertEquals("the anchor stays put", rect.left, bigger.left, 0.01f)
        assertEquals(rect.top, bigger.top, 0.01f)
        assertEquals(300f, bigger.width, 0.01f)
        assertEquals(60f, bigger.height, 0.01f)
    }

    @Test
    fun `a tap finds the edit under it, with a finger's worth of slack`() {
        val text = TextEdit(pageIndex = 0, rect = rect, text = "hello")
        assertTrue(text.boundsContain(EditPoint(150f, 70f)))
        // Just outside, but within reach of a fingertip.
        assertTrue(text.boundsContain(EditPoint(98f, 70f)))
        assertFalse(text.boundsContain(EditPoint(60f, 70f)))
    }

    @Test
    fun `a stroke is found near its line, not across its bounding box`() {
        val ink = InkEdit(
            pageIndex = 0,
            points = listOf(EditPoint(10f, 10f), EditPoint(200f, 200f)),
        )
        assertTrue("on a point of the stroke", ink.boundsContain(EditPoint(12f, 12f)))
        // Inside the bounding box but far from the diagonal itself.
        assertFalse("the empty corner is not the stroke", ink.boundsContain(EditPoint(190f, 20f)))
    }

    @Test
    fun `every edit gets its own identity`() {
        val one = TextEdit(pageIndex = 0, rect = rect, text = "a")
        val two = TextEdit(pageIndex = 0, rect = rect, text = "a")
        assertNotEquals(one.id, two.id)
        // And an edit changed by a drag is still the same edit.
        assertEquals(one.id, one.copy(rect = rect.movedBy(5f, 5f)).id)
    }

    // ---- a picture keeps its shape ------------------------------------------

    @Test
    fun `a picture pushed past the bottom edge shrinks instead of flattening`() {
        val wide = EditRect(left = 400f, top = 700f, width = 300f, height = 100f)
        val fitted = wide.fittedOnPage(pageWidth = 612f, pageHeight = 792f, minSide = 12f)

        assertEquals("it must stay on the page", true, fitted.right <= 612.01f && fitted.bottom <= 792.01f)
        assertEquals("and keep its proportions", 3f, fitted.aspect(), 0.01f)
    }

    @Test
    fun `a picture that already fits is left exactly as it is`() {
        val rect = EditRect(left = 40f, top = 60f, width = 180f, height = 60f)
        assertEquals(rect, rect.fittedOnPage(612f, 792f, minSide = 12f))
    }

    @Test
    fun `fitting never shrinks a picture below the smallest size it may have`() {
        val tiny = EditRect(left = 611f, top = 791f, width = 2f, height = 2f)
        val fitted = tiny.fittedOnPage(612f, 792f, minSide = 12f)

        assertEquals(12f, fitted.width, 0.01f)
        assertEquals(12f, fitted.height, 0.01f)
        assertEquals("pulled back onto the page to make room", 600f, fitted.left, 0.01f)
    }

    @Test
    fun `a collapsed box is treated as square rather than dividing by zero`() {
        val flat = EditRect(left = 10f, top = 10f, width = 50f, height = 0f)
        val fitted = flat.fittedOnPage(612f, 792f, minSide = 12f)

        assertEquals(1f, flat.aspect(), 0f)
        assertEquals(fitted.width, fitted.height, 0.01f)
    }

    @Test
    fun `a page of no known size leaves the rectangle alone`() {
        val rect = EditRect(left = -50f, top = -50f, width = 300f, height = 100f)
        assertEquals(rect, rect.fittedOnPage(0f, 0f, minSide = 12f))
    }

    // ---- dragging a corner --------------------------------------------------

    @Test
    fun `dragging a corner leaves the opposite one exactly where it was`() {
        val rect = EditRect(left = 100f, top = 100f, width = 200f, height = 80f)
        val pulled = rect.withCornerMoved(RectCorner.TOP_LEFT, dx = -30f, dy = -20f, minSide = 10f)

        assertEquals("the far corner is nailed down", 300f, pulled.right, 0.01f)
        assertEquals(180f, pulled.bottom, 0.01f)
        assertEquals(70f, pulled.left, 0.01f)
        assertEquals(80f, pulled.top, 0.01f)
    }

    @Test
    fun `a corner dragged past the far side stops rather than inverting`() {
        val rect = EditRect(left = 100f, top = 100f, width = 200f, height = 80f)
        val crossed = rect.withCornerMoved(RectCorner.BOTTOM_RIGHT, dx = -400f, dy = -400f, minSide = 10f)

        assertEquals(10f, crossed.width, 0.01f)
        assertEquals(10f, crossed.height, 0.01f)
        assertEquals("and stays anchored to the corner that was not moved", 100f, crossed.left, 0.01f)
        assertEquals(100f, crossed.top, 0.01f)
    }

    @Test
    fun `each corner grows the box away from its opposite`() {
        val rect = EditRect(left = 100f, top = 100f, width = 100f, height = 100f)
        for (corner in RectCorner.entries) {
            val anchor = rect.cornerAt(corner.opposite)
            val dragged = rect.withCornerMoved(
                corner,
                dx = if (corner == RectCorner.TOP_LEFT || corner == RectCorner.BOTTOM_LEFT) -20f else 20f,
                dy = if (corner == RectCorner.TOP_LEFT || corner == RectCorner.TOP_RIGHT) -20f else 20f,
                minSide = 10f,
            )
            assertEquals("$corner widened", 120f, dragged.width, 0.01f)
            assertEquals("$corner heightened", 120f, dragged.height, 0.01f)
            assertEquals("$corner kept its anchor", anchor.x, dragged.cornerAt(corner.opposite).x, 0.01f)
            assertEquals("$corner kept its anchor", anchor.y, dragged.cornerAt(corner.opposite).y, 0.01f)
        }
    }

    @Test
    fun `a picture dragged by any corner keeps its proportions`() {
        val rect = EditRect(left = 100f, top = 100f, width = 300f, height = 100f)
        for (corner in RectCorner.entries) {
            val dragged = rect.withCornerMovedKeepingShape(corner, dx = 60f, dy = 25f, minSide = 10f)
            assertEquals("$corner", 3f, dragged.aspect(), 0.01f)
            val anchor = rect.cornerAt(corner.opposite)
            assertEquals("$corner anchor x", anchor.x, dragged.cornerAt(corner.opposite).x, 0.01f)
            assertEquals("$corner anchor y", anchor.y, dragged.cornerAt(corner.opposite).y, 0.01f)
        }
    }

    @Test
    fun `a picture shrunk to nothing stops at the smallest size it may have`() {
        val rect = EditRect(left = 100f, top = 100f, width = 300f, height = 100f)
        val tiny = rect.withCornerMovedKeepingShape(RectCorner.BOTTOM_RIGHT, dx = -900f, dy = -900f, minSide = 12f)

        assertEquals(12f, tiny.width, 0.01f)
        assertEquals(4f, tiny.height, 0.01f)
        assertEquals(3f, tiny.aspect(), 0.01f)
    }
}
