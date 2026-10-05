package app.pdfmaster.feature.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoupeMathTest {

    @Test
    fun `the magnifier sits on the side away from the corner being moved`() {
        assertTrue(LoupeMath.onRight(0.1f))
        assertTrue(LoupeMath.onRight(0.49f))
        assertFalse(LoupeMath.onRight(0.5f))
        assertFalse(LoupeMath.onRight(0.95f))
    }

    @Test
    fun `in the middle of the photo the whole square is shown`() {
        val w = LoupeMath.window(500f, 400f, 50f, 1000, 800)
        assertEquals(450, w.srcLeft)
        assertEquals(350, w.srcTop)
        assertEquals(100, w.srcWidth)
        assertEquals(100, w.srcHeight)
        assertEquals(0f, w.dstLeft)
        assertEquals(1f, w.dstRight)
        assertFalse(w.isEmpty)
    }

    @Test
    fun `at the top-left corner the corner stays centred with dark beyond it`() {
        val w = LoupeMath.window(0f, 0f, 50f, 1000, 800)
        assertEquals(0, w.srcLeft)
        assertEquals(0, w.srcTop)
        assertEquals(50, w.srcWidth)
        assertEquals(50, w.srcHeight)
        assertEquals(0.5f, w.dstLeft)
        assertEquals(0.5f, w.dstTop)
        assertEquals(1f, w.dstRight)
        assertEquals(1f, w.dstBottom)
    }

    @Test
    fun `at the bottom-right corner the photo fills the top-left quarter`() {
        val w = LoupeMath.window(1000f, 800f, 50f, 1000, 800)
        assertEquals(950, w.srcLeft)
        assertEquals(750, w.srcTop)
        assertEquals(50, w.srcWidth)
        assertEquals(0f, w.dstLeft)
        assertEquals(0.5f, w.dstRight)
        assertEquals(0.5f, w.dstBottom)
    }

    @Test
    fun `the centre of the shown area is the corner, wherever it is`() {
        for ((x, y) in listOf(10f to 790f, 990f to 5f, 300f to 0f, 0f to 400f)) {
            val w = LoupeMath.window(x, y, 60f, 1000, 800)
            // Map the corner back through the window: it must land on 0.5, 0.5.
            val fx = w.dstLeft + (x - w.srcLeft) / w.srcWidth * (w.dstRight - w.dstLeft)
            val fy = w.dstTop + (y - w.srcTop) / w.srcHeight * (w.dstBottom - w.dstTop)
            assertEquals("x for $x,$y", 0.5f, fx, 0.02f)
            assertEquals("y for $x,$y", 0.5f, fy, 0.02f)
        }
    }

    @Test
    fun `a window off the photo is empty rather than a crash`() {
        assertTrue(LoupeMath.window(-500f, -500f, 50f, 1000, 800).isEmpty)
        assertTrue(LoupeMath.window(10f, 10f, 50f, 0, 0).isEmpty)
    }

    @Test
    fun `half span converts screen radius through the magnification to bitmap pixels`() {
        // 150 px radius at 2.5x on a bitmap shown at 0.5 screen px per bitmap px.
        assertEquals(120f, LoupeMath.halfSpan(150f, 2.5f, 2f), 0.001f)
    }
}
