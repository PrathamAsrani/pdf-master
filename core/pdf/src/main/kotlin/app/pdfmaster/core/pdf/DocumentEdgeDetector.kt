package app.pdfmaster.core.pdf

import app.pdfmaster.core.model.CropQuad
import app.pdfmaster.core.model.QuadPoint
import kotlin.math.abs
import kotlin.math.max

/**
 * Finds the page in a photo of a page, so its four corners are set before
 * anyone touches them.
 *
 * Pure Kotlin on a grid of brightness values — no ML Kit (it would bring the
 * network and Firebase into the manifest) and no OpenCV (ten megabytes of
 * native code for one function). Paper is almost always lighter than what it
 * lies on, and that is what this uses:
 *
 * 1. Blur until the text on the page is gone, so the page reads as one patch.
 * 2. Split light from dark at the brightness that best separates them (Otsu).
 * 3. Take the light patch under the middle of the photo — where people aim —
 *    or, failing that, the largest one.
 * 4. Its corners are its extremes along the two diagonals: top-left has the
 *    smallest x + y, bottom-right the largest, and so on.
 * 5. Refuse anything that is not plausibly a page: too small, the whole photo,
 *    a shape that does not fill its own quad, one that misses the middle of
 *    the frame, or one pinned to the frame's edge — a bright window is the
 *    classic false page. A refused photo is left
 *    uncropped, which is what the app did before this existed — a wrong
 *    automatic crop costs more than no crop.
 */
object DocumentEdgeDetector {

    /** [luma] is [width] × [height] brightness values, 0–255, row by row. Null when no page is found. */
    fun detect(luma: IntArray, width: Int, height: Int): CropQuad? {
        if (width < MIN_SIDE || height < MIN_SIDE || luma.size < width * height) return null
        val radius = max(2, max(width, height) / BLUR_DIVISOR)
        val smooth = boxBlur(boxBlur(luma, width, height, radius), width, height, radius)
        val threshold = otsu(smooth)
        val bright = BooleanArray(width * height) { smooth[it] > threshold }

        val component = componentAtCentre(bright, width, height) ?: largestComponent(bright, width, height) ?: return null
        val area = component.size.toFloat() / (width * height)
        if (area < MIN_AREA || area > MAX_AREA) return null

        var tl = 0; var tr = 0; var br = 0; var bl = 0
        var minSum = Int.MAX_VALUE; var maxSum = Int.MIN_VALUE; var minDiff = Int.MAX_VALUE; var maxDiff = Int.MIN_VALUE
        for (i in component) {
            val x = i % width; val y = i / width
            val sum = x + y; val diff = x - y
            if (sum < minSum) { minSum = sum; tl = i }
            if (sum > maxSum) { maxSum = sum; br = i }
            if (diff > maxDiff) { maxDiff = diff; tr = i }
            if (diff < minDiff) { minDiff = diff; bl = i }
        }
        fun point(i: Int) = QuadPoint((i % width).toFloat() / (width - 1), (i / width).toFloat() / (height - 1))
        val quad = CropQuad(point(tl), point(tr), point(br), point(bl))
        return quad.takeIf { plausible(it, area, width, height) }
    }

    /**
     * A page is a convex four-sided shape with sides of some length, and the
     * light patch fills most of the quad drawn through its corners — a blob
     * or an L-shaped glare does not.
     */
    internal fun plausible(quad: CropQuad, componentArea: Float, width: Int, height: Int): Boolean {
        val p = quad.points.map { it.x * width to it.y * height }
        // Convex, corners in order: every turn the same way.
        val turns = (0 until 4).map { i ->
            val (ax, ay) = p[i]; val (bx, by) = p[(i + 1) % 4]; val (cx, cy) = p[(i + 2) % 4]
            (bx - ax) * (cy - by) - (by - ay) * (cx - bx)
        }
        if (!(turns.all { it > 0 } || turns.all { it < 0 })) return false
        val minSide = MIN_SIDE_FRACTION * minOf(width, height)
        for (i in 0 until 4) {
            val (ax, ay) = p[i]; val (bx, by) = p[(i + 1) % 4]
            if (kotlin.math.hypot(bx - ax, by - ay) < minSide) return false
        }
        val quadArea = abs((0 until 4).sumOf { i ->
            val (ax, ay) = p[i]; val (bx, by) = p[(i + 1) % 4]
            (ax * by - bx * ay).toDouble()
        } / 2.0).toFloat() / (width * height)
        if (quadArea <= 0f) return false
        val fill = componentArea / quadArea
        if (fill !in MIN_FILL..MAX_FILL) return false
        // People aim at what they photograph: the page covers the middle of the
        // frame. A bright window or lamp off to one side is not the subject.
        if (!contains(p, width / 2f, height / 2f)) return false
        // A page runs off the frame at one corner at most; a shape pinned to
        // the edge along a whole side is the scene, not a sheet lying in it.
        val margin = EDGE_MARGIN * maxOf(width, height)
        val onEdge = p.count { (x, y) -> x <= margin || y <= margin || x >= width - 1 - margin || y >= height - 1 - margin }
        return onEdge <= 1
    }

    private fun contains(p: List<Pair<Float, Float>>, x: Float, y: Float): Boolean {
        var inside = false
        var j = p.size - 1
        for (i in p.indices) {
            val (xi, yi) = p[i]; val (xj, yj) = p[j]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    /** Separable box blur, edges clamped. Run twice it is close to a Gaussian. */
    internal fun boxBlur(src: IntArray, w: Int, h: Int, r: Int): IntArray {
        val tmp = IntArray(w * h)
        val out = IntArray(w * h)
        for (y in 0 until h) {
            var sum = 0
            for (k in -r..r) sum += src[y * w + k.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                tmp[y * w + x] = sum / (2 * r + 1)
                sum += src[y * w + (x + r + 1).coerceAtMost(w - 1)] - src[y * w + (x - r).coerceAtLeast(0)]
            }
        }
        for (x in 0 until w) {
            var sum = 0
            for (k in -r..r) sum += tmp[k.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                out[y * w + x] = sum / (2 * r + 1)
                sum += tmp[(y + r + 1).coerceAtMost(h - 1) * w + x] - tmp[(y - r).coerceAtLeast(0) * w + x]
            }
        }
        return out
    }

    /** Otsu's threshold: the brightness that maximises the variance between the two classes. */
    internal fun otsu(values: IntArray): Int {
        val histogram = IntArray(256)
        for (v in values) histogram[v.coerceIn(0, 255)]++
        val total = values.size.toDouble()
        val sumAll = (0..255).sumOf { it.toDouble() * histogram[it] }
        var sumBack = 0.0; var weightBack = 0.0; var best = 0.0; var threshold = 127
        for (t in 0..255) {
            weightBack += histogram[t]
            if (weightBack == 0.0) continue
            val weightFore = total - weightBack
            if (weightFore == 0.0) break
            sumBack += t.toDouble() * histogram[t]
            val meanBack = sumBack / weightBack
            val meanFore = (sumAll - sumBack) / weightFore
            val between = weightBack * weightFore * (meanBack - meanFore) * (meanBack - meanFore)
            if (between > best) { best = between; threshold = t }
        }
        return threshold
    }

    /** The light patch under the centre, or the nearest light pixel to it within the middle fifth. */
    private fun componentAtCentre(bright: BooleanArray, w: Int, h: Int): IntArray? {
        val cx = w / 2; val cy = h / 2
        val reach = minOf(w, h) / 10
        var seed = -1
        var bestDistance = Int.MAX_VALUE
        for (y in (cy - reach)..(cy + reach)) for (x in (cx - reach)..(cx + reach)) {
            if (x !in 0 until w || y !in 0 until h || !bright[y * w + x]) continue
            val d = abs(x - cx) + abs(y - cy)
            if (d < bestDistance) { bestDistance = d; seed = y * w + x }
        }
        return if (seed < 0) null else flood(bright, w, h, seed, BooleanArray(w * h))
    }

    private fun largestComponent(bright: BooleanArray, w: Int, h: Int): IntArray? {
        val seen = BooleanArray(w * h)
        var best: IntArray? = null
        for (i in bright.indices) {
            if (!bright[i] || seen[i]) continue
            val component = flood(bright, w, h, i, seen)
            if (component.size > (best?.size ?: 0)) best = component
        }
        return best
    }

    /** Four-connected flood fill from [seed], iterative so a large page cannot overflow the stack. */
    private fun flood(bright: BooleanArray, w: Int, h: Int, seed: Int, seen: BooleanArray): IntArray {
        val stack = IntArray(w * h)
        val out = IntArray(w * h)
        var top = 0; var count = 0
        stack[top++] = seed; seen[seed] = true
        while (top > 0) {
            val i = stack[--top]
            out[count++] = i
            val x = i % w; val y = i / w
            if (x > 0 && bright[i - 1] && !seen[i - 1]) { seen[i - 1] = true; stack[top++] = i - 1 }
            if (x < w - 1 && bright[i + 1] && !seen[i + 1]) { seen[i + 1] = true; stack[top++] = i + 1 }
            if (y > 0 && bright[i - w] && !seen[i - w]) { seen[i - w] = true; stack[top++] = i - w }
            if (y < h - 1 && bright[i + w] && !seen[i + w]) { seen[i + w] = true; stack[top++] = i + w }
        }
        return out.copyOf(count)
    }

    private const val MIN_SIDE = 32
    /** Blur radius as a fraction of the long side: enough to melt 10pt text at analysis size. */
    private const val BLUR_DIVISOR = 70
    /** A page smaller than this is not what the photo was taken of. */
    private const val MIN_AREA = 0.12f
    /** Larger, and the "page" is the whole photo — a white desk, or a close-up with no edges. */
    private const val MAX_AREA = 0.97f
    private const val MIN_SIDE_FRACTION = 0.2f
    private const val MIN_FILL = 0.85f
    private const val MAX_FILL = 1.12f
    /** Within this fraction of the frame, a corner counts as on its edge. */
    private const val EDGE_MARGIN = 0.012f
}
