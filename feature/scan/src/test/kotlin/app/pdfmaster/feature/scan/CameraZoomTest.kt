package app.pdfmaster.feature.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraZoomTest {

    @Test
    fun `pinching multiplies the ratio and stays inside the camera's range`() {
        assertEquals(2f, CameraZoom.pinch(1f, 2f, 1f, 8f))
        assertEquals(8f, CameraZoom.pinch(4f, 3f, 1f, 8f))
        assertEquals(1f, CameraZoom.pinch(1.2f, 0.5f, 1f, 8f))
        assertEquals(0.6f, CameraZoom.pinch(1f, 0.1f, 0.6f, 10f), 0.0001f)
    }

    @Test
    fun `a broken pinch scale leaves the zoom alone`() {
        assertEquals(3f, CameraZoom.pinch(3f, Float.NaN, 1f, 8f))
        assertEquals(3f, CameraZoom.pinch(3f, 0f, 1f, 8f))
        assertEquals(3f, CameraZoom.pinch(3f, -2f, 1f, 8f))
        assertEquals(8f, CameraZoom.pinch(12f, 1f, 1f, 8f))
    }

    @Test
    fun `chips match what the camera can do`() {
        assertEquals(listOf(1f, 2f, 5f), CameraZoom.presets(1f, 10f))
        assertEquals(listOf(0.5f, 1f, 2f, 5f), CameraZoom.presets(0.5f, 30f))
        assertEquals(listOf(0.6f, 1f, 2f), CameraZoom.presets(0.6f, 4f))
        assertEquals(listOf(1f), CameraZoom.presets(1f, 1f))
        assertEquals(listOf(1f, 2f), CameraZoom.presets(1f, 2f))
    }

    @Test
    fun `the chip at the current ratio is lit, and none between steps`() {
        val presets = listOf(1f, 2f, 5f)
        assertEquals(2f, CameraZoom.selectedPreset(2.02f, presets))
        assertNull(CameraZoom.selectedPreset(3f, presets))
    }

    @Test
    fun `labels show one decimal only when needed`() {
        assertEquals("1×", CameraZoom.label(1f))
        assertEquals("2.5×", CameraZoom.label(2.5f))
        assertEquals("0.6×", CameraZoom.label(0.6f))
        assertEquals("10×", CameraZoom.label(9.98f))
        assertEquals("1.3×", CameraZoom.label(1.26f))
    }
}
