package app.pdfmaster.core.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deciding whether a picture can go into a PDF as its own bytes. Getting this
 * wrong one way costs quality and size on every photo; the other way puts a
 * picture in the file that half the readers in the world draw wrongly.
 */
class JpegInfoTest {

    @Test
    fun `a baseline colour JPEG is read and can be embedded`() {
        val info = requireNotNull(JpegInfo.read(TestImages.jpeg(64, 48)))
        assertEquals(64, info.width)
        assertEquals(48, info.height)
        assertEquals(3, info.components)
        assertEquals(8, info.precision)
        assertEquals(0xC0, info.frameMarker)
        assertEquals(1, info.orientation)
        assertTrue(info.embeddable)
    }

    @Test
    fun `gray and progressive JPEGs can be embedded too`() {
        val gray = requireNotNull(JpegInfo.read(TestImages.jpeg(32, 32, gray = true)))
        assertEquals(1, gray.components)
        assertTrue(gray.embeddable)

        val progressive = requireNotNull(JpegInfo.read(TestImages.jpeg(32, 32, progressive = true)))
        assertEquals(0xC2, progressive.frameMarker)
        assertTrue(progressive.embeddable)
    }

    @Test
    fun `EXIF orientation is read in both byte orders`() {
        val jpeg = TestImages.jpeg(40, 20)
        for (orientation in 1..8) {
            assertEquals(orientation, JpegInfo.read(TestImages.withExifOrientation(jpeg, orientation))?.orientation)
            assertEquals(
                orientation,
                JpegInfo.read(TestImages.withExifOrientation(jpeg, orientation, bigEndian = true))?.orientation,
            )
        }
    }

    @Test
    fun `quarter-turn orientations become turns, mirrored ones are redrawn`() {
        val jpeg = TestImages.jpeg(40, 20)
        fun info(o: Int) = requireNotNull(JpegInfo.read(TestImages.withExifOrientation(jpeg, o)))

        assertEquals(0, info(1).quarterTurns)
        assertEquals(1, info(6).quarterTurns)
        assertEquals(2, info(3).quarterTurns)
        assertEquals(3, info(8).quarterTurns)
        for (o in listOf(1, 3, 6, 8)) assertTrue("orientation $o", info(o).embeddable)
        for (o in listOf(2, 4, 5, 7)) assertFalse("orientation $o", info(o).embeddable)
    }

    @Test
    fun `CMYK, 12-bit and arithmetic-coded frames are redrawn, not embedded`() {
        assertFalse(header(components = 4).embeddable)
        assertFalse(header(precision = 12).embeddable)
        assertFalse(header(frame = 0xC9).embeddable)
        assertTrue(header().embeddable)
    }

    @Test
    fun `a frame with no height yet (DNL) is not embedded`() {
        assertFalse(header(height = 0).embeddable)
    }

    @Test
    fun `anything that is not a JPEG reads as null`() {
        assertNull(JpegInfo.read(ByteArray(0)))
        assertNull(JpegInfo.read("%PDF-1.4".toByteArray()))
        assertNull(JpegInfo.read(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())))
        // SOI, then a segment whose length runs past the end of the file.
        assertNull(JpegInfo.read(byteArrayOf(-1, -40, -1, -32, 0x7F, 0x7F, 0, 0)))
    }

    @Test
    fun `a truncated JPEG with no frame header reads as null`() {
        val jpeg = TestImages.jpeg(16, 16)
        assertNull(JpegInfo.read(jpeg.copyOfRange(0, 20)))
    }

    /** SOI, fill bytes, then one SOF segment built to order. */
    private fun header(
        components: Int = 3,
        precision: Int = 8,
        frame: Int = 0xC0,
        height: Int = 10,
    ): JpegInfo {
        val length = 8 + 3 * components
        val bytes = mutableListOf(0xFF, 0xD8, 0xFF, 0xFF, frame, length shr 8, length and 0xFF, precision, height shr 8, height and 0xFF, 0, 20, components)
        repeat(components) { bytes += listOf(it + 1, 0x11, 0) }
        return requireNotNull(JpegInfo.read(bytes.map { it.toByte() }.toByteArray()))
    }
}
