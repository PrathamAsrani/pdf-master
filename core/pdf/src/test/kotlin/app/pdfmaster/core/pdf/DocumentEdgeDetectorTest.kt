package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.CropQuad
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import javax.imageio.ImageIO
import kotlin.random.Random

/** Finding the page in a photo, on images whose page corners are known. */
class DocumentEdgeDetectorTest {

    private val w = 240
    private val h = 320

    /** A [background] photo with a page of [paper] brightness at [corners] (pixels), lined with text. */
    private fun photo(corners: List<Pair<Float, Float>>, background: Int = 70, paper: Int = 235, text: Boolean = true, noise: Int = 8): IntArray {
        val rnd = Random(1)
        return IntArray(w * h) { i ->
            val x = (i % w).toFloat(); val y = (i / w).toFloat()
            val inside = inPolygon(x, y, corners)
            var v = if (inside) paper else background
            // Lines of "text": thin dark bands every 9px inside the page.
            if (inside && text && (i / w) % 9 in 0..1 && (i % w) % 23 < 17) v = 40
            (v + rnd.nextInt(-noise, noise + 1)).coerceIn(0, 255)
        }
    }

    private fun inPolygon(x: Float, y: Float, p: List<Pair<Float, Float>>): Boolean {
        var inside = false
        var j = p.size - 1
        for (i in p.indices) {
            val (xi, yi) = p[i]; val (xj, yj) = p[j]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    private fun assertCorners(expected: List<Pair<Float, Float>>, quad: CropQuad?, tolerance: Float = 0.035f) {
        assertNotNull("no page found", quad)
        quad!!.points.zip(expected).forEachIndexed { k, (got, want) ->
            assertEquals("corner $k x", want.first / (w - 1), got.x, tolerance)
            assertEquals("corner $k y", want.second / (h - 1), got.y, tolerance)
        }
    }

    @Test
    fun `a straight page on a dark desk is found corner for corner`() {
        val corners = listOf(40f to 50f, 200f to 50f, 200f to 280f, 40f to 280f)
        assertCorners(corners, DocumentEdgeDetector.detect(photo(corners), w, h))
    }

    @Test
    fun `a page photographed at an angle keeps its corners in order`() {
        val corners = listOf(55f to 40f, 205f to 62f, 190f to 290f, 30f to 268f)
        assertCorners(corners, DocumentEdgeDetector.detect(photo(corners), w, h))
    }

    @Test
    fun `dense text on the page does not break it into pieces`() {
        val corners = listOf(30f to 30f, 210f to 35f, 205f to 295f, 35f to 290f)
        val img = photo(corners).also { arr ->
            // Heavier text: every other row band dark.
            for (i in arr.indices) if (inPolygon((i % w).toFloat(), (i / w).toFloat(), corners) && (i / w) % 4 == 0) arr[i] = 30
        }
        assertCorners(corners, DocumentEdgeDetector.detect(img, w, h))
    }

    @Test
    fun `a grey page on a black desk works as well as white on wood`() {
        val corners = listOf(40f to 50f, 200f to 50f, 200f to 280f, 40f to 280f)
        assertCorners(corners, DocumentEdgeDetector.detect(photo(corners, background = 15, paper = 170), w, h))
    }

    @Test
    fun `the real desk photo is cropped to the invoice`() {
        val image = ImageIO.read(requireNotNull(javaClass.getResourceAsStream("/desk-invoice.jpg")))
        val luma = IntArray(image.width * image.height) { i ->
            val rgb = image.getRGB(i % image.width, i / image.width)
            ((rgb shr 16 and 0xFF) * 299 + (rgb shr 8 and 0xFF) * 587 + (rgb and 0xFF) * 114) / 1000
        }
        val quad = DocumentEdgeDetector.detect(luma, image.width, image.height)
        // The invoice's corners in the full 3000×4000 photo it was drawn into.
        val expected = listOf(520f / 3000 to 620f / 4000, 2480f / 3000 to 820f / 4000, 2660f / 3000 to 3420f / 4000, 330f / 3000 to 3260f / 4000)
        assertNotNull(quad)
        quad!!.points.zip(expected).forEachIndexed { k, (got, want) ->
            assertEquals("corner $k x", want.first, got.x, 0.03f)
            assertEquals("corner $k y", want.second, got.y, 0.03f)
        }
    }

    @Test
    fun `a photo with no page in it is left alone`() {
        assertNull("all white", DocumentEdgeDetector.detect(IntArray(w * h) { 240 }, w, h))
        assertNull("all dark", DocumentEdgeDetector.detect(IntArray(w * h) { 30 }, w, h))
        val rnd = Random(3)
        assertNull("noise", DocumentEdgeDetector.detect(IntArray(w * h) { rnd.nextInt(256) }, w, h))
    }

    @Test
    fun `a scrap of paper too small to be the subject is ignored`() {
        val corners = listOf(100f to 140f, 140f to 140f, 140f to 180f, 100f to 180f)
        assertNull(DocumentEdgeDetector.detect(photo(corners), w, h))
    }

    @Test
    fun `a page filling the whole frame is not cropped`() {
        val corners = listOf(-5f to -5f, 245f to -5f, 245f to 325f, -5f to 325f)
        assertNull(DocumentEdgeDetector.detect(photo(corners), w, h))
    }

    @Test
    fun `a dark page on a light desk is refused rather than cropped to the desk`() {
        val corners = listOf(40f to 50f, 200f to 50f, 200f to 280f, 40f to 280f)
        assertNull(DocumentEdgeDetector.detect(photo(corners, background = 230, paper = 60, text = false), w, h))
    }

    @Test
    fun `a bright blob that is not four-sided is refused`() {
        val cx = 120f; val cy = 160f
        val disc = IntArray(w * h) { i ->
            val dx = (i % w) - cx; val dy = (i / w) - cy
            if (dx * dx + dy * dy < 90f * 90f) 235 else 60
        }
        assertNull(DocumentEdgeDetector.detect(disc, w, h))
    }

    @Test
    fun `tiny or truncated input is refused, not a crash`() {
        assertNull(DocumentEdgeDetector.detect(IntArray(10), 5, 2))
        assertNull(DocumentEdgeDetector.detect(IntArray(100), w, h))
    }

    @Test
    fun `otsu splits two populations between them`() {
        val values = IntArray(1000) { if (it < 600) 50 + it % 10 else 200 + it % 10 }
        val t = DocumentEdgeDetector.otsu(values)
        assert(t in 59..199) { "threshold $t" }
    }

    @Test
    fun `blur keeps a flat image flat and smooths an edge`() {
        assertEquals(100, DocumentEdgeDetector.boxBlur(IntArray(400) { 100 }, 20, 20, 3)[210])
        val step = IntArray(400) { if (it % 20 < 10) 0 else 200 }
        val blurred = DocumentEdgeDetector.boxBlur(step, 20, 20, 2)
        assert(blurred[10 * 20 + 9] in 1..199)
    }

    @Test
    fun `a bright window at the side of a room is not a page`() {
        // Bright rectangle against the left edge, away from the centre: what a
        // photo of a room with a window looks like to this detector.
        val window = listOf(0f to 30f, 70f to 40f, 70f to 200f, 0f to 210f)
        assertNull(DocumentEdgeDetector.detect(photo(window, background = 120, paper = 245, text = false), w, h))
    }

    @Test
    fun `a page off to one side of the frame, missing the centre, is not taken`() {
        val corners = listOf(130f to 20f, 230f to 20f, 230f to 140f, 130f to 140f)
        assertNull(DocumentEdgeDetector.detect(photo(corners), w, h))
    }

    @Test
    fun `a page with one corner just off the frame is still found`() {
        val corners = listOf(30f to 40f, 215f to 30f, 239f to 300f, 25f to 290f)
        assertNotNull(DocumentEdgeDetector.detect(photo(corners), w, h))
    }
}
