package app.pdfmaster.core.pdf

import app.pdfmaster.core.pdf.PdfImageExtractor.Encoding
import app.pdfmaster.core.pdf.PdfImageExtractor.ExtractedImage
import app.pdfmaster.core.pdf.PdfImageExtractor.OpenResult
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Taking the pictures back out of a PDF. Every document here is built object
 * by object, so each test states what the file holds and checks what came out
 * against it — byte for byte for a JPEG, pixel for pixel for raw samples.
 */
class PdfImageExtractorTest {

    private val photo = TestImages.jpeg(64, 48)

    private fun open(pdf: ByteArray, password: String = ""): PdfImageExtractor =
        (PdfImageExtractor.open(pdf, password) as OpenResult.Opened).extractor

    /** A catalog and page tree over [pages] page objects numbered from 10, each given [resources]. */
    private fun pdf(vararg resources: String, build: TestImages.Pdf.() -> Unit): ByteArray {
        val kids = resources.indices.joinToString(" ") { "${10 + it} 0 R" }
        return TestImages.Pdf().apply {
            obj(1, "<< /Type /Catalog /Pages 2 0 R >>")
            obj(2, "<< /Type /Pages /Count ${resources.size} /Kids [$kids] >>")
            resources.forEachIndexed { i, res ->
                obj(10 + i, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] /Resources $res /Contents 9 0 R >>")
            }
            stream(9, "", "q 100 0 0 100 0 0 cm /Im0 Do Q".toByteArray())
            build()
        }.bytes()
    }

    private fun jpegImage(w: Int = 64, h: Int = 48, extra: String = "") =
        "/Type /XObject /Subtype /Image /Width $w /Height $h /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode $extra"

    @Test
    fun `a JPEG in the file comes out as exactly the bytes that went in`() {
        val file = pdf("<< /XObject << /Im0 20 0 R >> >>") { stream(20, jpegImage(), photo) }
        val extractor = open(file)
        val images = extractor.images()

        assertEquals(1, images.size)
        assertEquals(Encoding.JPEG, images[0].encoding)
        assertEquals(64 to 48, images[0].width to images[0].height)
        val out = extractor.read(images[0]) as ExtractedImage.Jpeg
        assertFalse(out.needsRedraw)
        assertArrayEquals(photo, out.bytes)
    }

    @Test
    fun `a JPEG that was also deflated is inflated back to the JPEG`() {
        val file = pdf("<< /XObject << /Im0 20 0 R >> >>") {
            stream(
                20,
                "/Type /XObject /Subtype /Image /Width 64 /Height 48 /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter [/FlateDecode /DCTDecode]",
                TestImages.deflate(photo),
            )
        }
        val extractor = open(file)
        assertArrayEquals(photo, (extractor.read(extractor.images()[0]) as ExtractedImage.Jpeg).bytes)
    }

    @Test
    fun `one picture used on several pages is one picture, credited to the first`() {
        val res = "<< /XObject << /Im0 20 0 R >> >>"
        val file = pdf(res, res, res) { stream(20, jpegImage(), photo) }
        val images = open(file).images()
        assertEquals(1, images.size)
        assertEquals(0, images[0].pageIndex)
    }

    @Test
    fun `two identical pictures stored twice are two pictures`() {
        // Told apart by object number, not by value — the lesson of the page-walk bug.
        val file = pdf("<< /XObject << /A 20 0 R /B 21 0 R >> >>") {
            stream(20, jpegImage(), photo)
            stream(21, jpegImage(), photo)
        }
        assertEquals(listOf(20, 21), open(file).images().map { it.objectNumber })
    }

    @Test
    fun `pictures inside a form XObject and a tiling pattern are found`() {
        val file = pdf("<< /XObject << /Fm0 30 0 R >> /Pattern << /P0 31 0 R >> >>") {
            stream(30, "/Type /XObject /Subtype /Form /BBox [0 0 10 10] /Resources << /XObject << /Im1 20 0 R >> >>", "/Im1 Do".toByteArray())
            stream(31, "/PatternType 1 /PaintType 1 /TilingType 1 /BBox [0 0 10 10] /XStep 10 /YStep 10 /Resources << /XObject << /Im2 21 0 R >> >>", "/Im2 Do".toByteArray())
            stream(20, jpegImage(), photo)
            stream(21, jpegImage(32, 32), TestImages.jpeg(32, 32))
        }
        assertEquals(listOf(20, 21), open(file).images().map { it.objectNumber })
    }

    @Test
    fun `a form that contains itself does not loop for ever`() {
        val file = pdf("<< /XObject << /Fm0 30 0 R >> >>") {
            stream(30, "/Type /XObject /Subtype /Form /BBox [0 0 1 1] /Resources << /XObject << /Fm0 30 0 R /Im0 20 0 R >> >>", ByteArray(0))
            stream(20, jpegImage(), photo)
        }
        assertEquals(listOf(20), open(file).images().map { it.objectNumber })
    }

    @Test
    fun `stencil masks and slivers are not pictures`() {
        val file = pdf("<< /XObject << /Mask 20 0 R /Rule 21 0 R /Photo 22 0 R >> >>") {
            stream(20, "/Type /XObject /Subtype /Image /Width 64 /Height 64 /ImageMask true /BitsPerComponent 1", ByteArray(512))
            stream(21, "/Type /XObject /Subtype /Image /Width 800 /Height 2 /ColorSpace /DeviceGray /BitsPerComponent 8", ByteArray(1600))
            stream(22, jpegImage(), photo)
        }
        assertEquals(listOf(22), open(file).images().map { it.objectNumber })
    }

    @Test
    fun `formats without a decoder here are listed as unreadable, not dropped`() {
        val file = pdf("<< /XObject << /A 20 0 R /B 21 0 R /C 22 0 R /D 23 0 R >> >>") {
            stream(20, "/Type /XObject /Subtype /Image /Width 64 /Height 64 /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /JPXDecode", ByteArray(10))
            stream(21, "/Type /XObject /Subtype /Image /Width 64 /Height 64 /ColorSpace /DeviceGray /BitsPerComponent 1 /Filter /JBIG2Decode", ByteArray(10))
            stream(22, "/Type /XObject /Subtype /Image /Width 64 /Height 64 /ColorSpace /DeviceGray /BitsPerComponent 1 /Filter /CCITTFaxDecode", ByteArray(10))
            stream(23, "/Type /XObject /Subtype /Image /Width 64 /Height 64 /ColorSpace [/Lab << /WhitePoint [1 1 1] >>] /BitsPerComponent 8", ByteArray(64 * 64 * 3))
        }
        val extractor = open(file)
        val images = extractor.images()
        assertEquals(4, images.size)
        assertTrue(images.all { it.encoding == Encoding.UNSUPPORTED && !it.readable })
        assertNull(extractor.read(images[0]))
    }

    @Test
    fun `a raw image too big to hold is reported as too large`() {
        val file = pdf("<< /XObject << /Huge 20 0 R >> >>") {
            stream(20, "/Type /XObject /Subtype /Image /Width 10000 /Height 10000 /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /FlateDecode", ByteArray(8))
        }
        assertEquals(Encoding.TOO_LARGE, open(file).images().single().encoding)
    }

    @Test
    fun `raw RGB samples are decoded pixel for pixel`() {
        val w = 16
        val h = 16
        val samples = ByteArrayOutputStream().apply {
            for (y in 0 until h) for (x in 0 until w) {
                write(x * 16); write(y * 16); write(200)
            }
        }.toByteArray()
        val file = pdf("<< /XObject << /Im0 20 0 R >> >>") {
            stream(20, "/Type /XObject /Subtype /Image /Width $w /Height $h /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /FlateDecode", TestImages.deflate(samples))
        }
        val extractor = open(file)
        val pixels = extractor.read(extractor.images().single()) as ExtractedImage.Pixels
        assertEquals(w to h, pixels.width to pixels.height)
        assertEquals(0xFF000000.toInt() or (3 * 16 shl 16) or (5 * 16 shl 8) or 200, pixels.argb[5 * w + 3])
    }

    @Test
    fun `PNG-predicted samples are un-predicted`() {
        // Predictor 15 (PNG, "Up" on every row): each row is stored as its
        // difference from the row above, the way most PDF writers store images.
        val w = 16
        val h = 16
        val rows = Array(h) { y -> ByteArray(w) { x -> ((x + y) * 8).toByte() } }
        val predicted = ByteArrayOutputStream().apply {
            for (y in 0 until h) {
                write(2)
                for (x in 0 until w) write((rows[y][x] - (if (y == 0) 0 else rows[y - 1][x])) and 0xFF)
            }
        }.toByteArray()
        val file = pdf("<< /XObject << /Im0 20 0 R >> >>") {
            stream(
                20,
                "/Type /XObject /Subtype /Image /Width $w /Height $h /ColorSpace /DeviceGray /BitsPerComponent 8 /Filter /FlateDecode /DecodeParms << /Predictor 15 /Colors 1 /Columns $w >>",
                TestImages.deflate(predicted),
            )
        }
        val extractor = open(file)
        val pixels = extractor.read(extractor.images().single()) as ExtractedImage.Pixels
        val v = (7 + 9) * 8
        assertEquals(0xFF000000.toInt() or (v shl 16) or (v shl 8) or v, pixels.argb[9 * w + 7])
    }

    @Test
    fun `a 1-bit palette image looks up its colours`() {
        // Two colours, orange and teal; alternate columns, 1 bit per pixel.
        val w = 16
        val h = 16
        val row = byteArrayOf(0b01010101, 0b01010101)
        val samples = ByteArray(h * 2) { row[it % 2] }
        val file = pdf("<< /XObject << /Im0 20 0 R >> >>") {
            stream(20, "/Type /XObject /Subtype /Image /Width $w /Height $h /ColorSpace [/Indexed /DeviceRGB 1 <FF8000 008080>] /BitsPerComponent 1", samples)
        }
        val extractor = open(file)
        val pixels = extractor.read(extractor.images().single()) as ExtractedImage.Pixels
        assertEquals(0xFFFF8000.toInt(), pixels.argb[0])
        assertEquals(0xFF008080.toInt(), pixels.argb[1])
    }

    @Test
    fun `a Decode array of 1 0 inverts a gray image`() {
        val file = pdf("<< /XObject << /Im0 20 0 R >> >>") {
            stream(20, "/Type /XObject /Subtype /Image /Width 16 /Height 16 /ColorSpace /DeviceGray /BitsPerComponent 8 /Decode [1 0]", ByteArray(256))
        }
        val extractor = open(file)
        assertEquals(0xFFFFFFFF.toInt(), (extractor.read(extractor.images().single()) as ExtractedImage.Pixels).argb[0])
    }

    @Test
    fun `CMYK and ICC-based samples come out as RGB`() {
        val file = pdf("<< /XObject << /Cmyk 20 0 R /Icc 21 0 R >> >>") {
            // Pure cyan in CMYK.
            stream(20, "/Type /XObject /Subtype /Image /Width 16 /Height 16 /ColorSpace /DeviceCMYK /BitsPerComponent 8",
                ByteArray(16 * 16 * 4) { if (it % 4 == 0) -1 else 0 })
            stream(21, "/Type /XObject /Subtype /Image /Width 16 /Height 16 /ColorSpace [/ICCBased 22 0 R] /BitsPerComponent 8",
                ByteArray(16 * 16 * 3) { if (it % 3 == 1) -1 else 0 })
            stream(22, "/N 3", ByteArray(4))
        }
        val extractor = open(file)
        val (cmyk, icc) = extractor.images()
        assertEquals(0xFF00FFFF.toInt(), (extractor.read(cmyk) as ExtractedImage.Pixels).argb[0])
        assertEquals(0xFF00FF00.toInt(), (extractor.read(icc) as ExtractedImage.Pixels).argb[0])
    }

    @Test
    fun `a soft mask lays the picture on white instead of black`() {
        // Solid black, with a mask that hides the left half and half-shows the right.
        val file = pdf("<< /XObject << /Im0 20 0 R >> >>") {
            stream(20, "/Type /XObject /Subtype /Image /Width 16 /Height 16 /ColorSpace /DeviceRGB /BitsPerComponent 8 /SMask 21 0 R", ByteArray(16 * 16 * 3))
            stream(21, "/Type /XObject /Subtype /Image /Width 16 /Height 16 /ColorSpace /DeviceGray /BitsPerComponent 8",
                ByteArray(256) { if (it % 16 < 8) 0 else 128.toByte() })
        }
        val extractor = open(file)
        val pixels = (extractor.read(extractor.images().single()) as ExtractedImage.Pixels).argb
        assertEquals(0xFFFFFFFF.toInt(), pixels[0])
        val halfway = pixels[15] and 0xFF
        assertTrue("got $halfway", halfway in 120..130)
    }

    @Test
    fun `a JPEG with a mask or in CMYK is marked for redrawing`() {
        val file = pdf("<< /XObject << /Masked 20 0 R /Cmyk 21 0 R >> >>") {
            stream(20, jpegImage(extra = "/SMask 22 0 R"), photo)
            stream(21, "/Type /XObject /Subtype /Image /Width 64 /Height 48 /ColorSpace /DeviceCMYK /BitsPerComponent 8 /Filter /DCTDecode", photo)
            stream(22, "/Type /XObject /Subtype /Image /Width 64 /Height 48 /ColorSpace /DeviceGray /BitsPerComponent 8", ByteArray(64 * 48))
        }
        val extractor = open(file)
        val (masked, cmyk) = extractor.images().map { extractor.read(it) as ExtractedImage.Jpeg }
        assertTrue(masked.needsRedraw)
        assertTrue(masked.mask != null)
        assertTrue(cmyk.needsRedraw && cmyk.cmyk)
    }

    @Test
    fun `truncated samples fill with white rather than failing the picture`() {
        val file = pdf("<< /XObject << /Im0 20 0 R >> >>") {
            stream(20, "/Type /XObject /Subtype /Image /Width 16 /Height 16 /ColorSpace /DeviceGray /BitsPerComponent 8", ByteArray(16 * 4))
        }
        val extractor = open(file)
        val pixels = (extractor.read(extractor.images().single()) as ExtractedImage.Pixels).argb
        assertEquals(0xFF000000.toInt(), pixels[0])
        assertEquals(0xFFFFFFFF.toInt(), pixels[16 * 15])
    }

    @Test
    fun `a document with no pictures lists none`() {
        val plain = requireNotNull(javaClass.getResourceAsStream("/protected/plain.pdf")).use { it.readBytes() }
        val extractor = open(plain)
        assertEquals(2, extractor.pageCount)
        assertTrue(extractor.images().isEmpty())
    }

    @Test
    fun `a password-protected file asks for its password, and opens with it`() {
        val locked = requireNotNull(javaClass.getResourceAsStream("/protected/aes-128.pdf")).use { it.readBytes() }
        assertSame(OpenResult.NeedsPassword, PdfImageExtractor.open(locked))
        assertSame(OpenResult.NeedsPassword, PdfImageExtractor.open(locked, "wrong"))
        assertEquals(2, open(locked, "open sesame").pageCount)

        // Encrypted only against printing and copying: opens with no password at all.
        val ownerOnly = requireNotNull(javaClass.getResourceAsStream("/protected/owner-only-aes-128.pdf")).use { it.readBytes() }
        assertEquals(2, open(ownerOnly).pageCount)
    }
}
