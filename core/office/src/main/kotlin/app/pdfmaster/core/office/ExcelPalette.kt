package app.pdfmaster.core.office

import kotlin.math.roundToInt

/**
 * The three ways a spreadsheet names a colour, resolved to 0xRRGGBB.
 *
 * - `rgb="FFC00000"`: ARGB written out. The alpha is ignored, as Excel does.
 * - `indexed="10"`: the legacy 64-entry palette from the .xls days, still
 *   written by Excel for its standard colours.
 * - `theme="4" tint="0.4"`: a slot in the workbook's theme, lightened or
 *   darkened by a tint — what every "Accent 1, Lighter 40%" swatch produces.
 *   Most modern files colour their headers this way, so a reader that ignores
 *   themes shows them uncoloured.
 */
object ExcelPalette {

    fun indexed(index: Int): Int? = INDEXED.getOrNull(index)

    /**
     * A theme slot as Excel numbers them. The theme XML lists dk1, lt1, dk2,
     * lt2, accent1–6, hlink, folHlink, but slots 0–3 swap the light and dark
     * pairs: theme="0" is lt1 (the background white) and theme="1" is dk1.
     */
    fun theme(slot: Int, scheme: List<Int>): Int? {
        val order = when (slot) {
            0 -> 1
            1 -> 0
            2 -> 3
            3 -> 2
            else -> slot
        }
        return scheme.getOrNull(order)
    }

    /**
     * Excel's tint, applied in HSL: a positive tint moves the lightness that
     * fraction of the way to white, a negative one that fraction to black.
     */
    fun tint(rgb: Int, tint: Double): Int {
        if (tint == 0.0) return rgb
        val r = (rgb shr 16 and 0xFF) / 255.0
        val g = (rgb shr 8 and 0xFF) / 255.0
        val b = (rgb and 0xFF) / 255.0
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        var l = (max + min) / 2
        val d = max - min
        var h = 0.0
        var s = 0.0
        if (d != 0.0) {
            s = if (l > 0.5) d / (2 - max - min) else d / (max + min)
            h = when (max) {
                r -> ((g - b) / d + (if (g < b) 6 else 0)) / 6
                g -> ((b - r) / d + 2) / 6
                else -> ((r - g) / d + 4) / 6
            }
        }
        l = if (tint < 0) l * (1 + tint) else l * (1 - tint) + tint
        fun hue(p: Double, q: Double, t0: Double): Double {
            var t = t0
            if (t < 0) t += 1.0
            if (t > 1) t -= 1.0
            return when {
                t < 1.0 / 6 -> p + (q - p) * 6 * t
                t < 1.0 / 2 -> q
                t < 2.0 / 3 -> p + (q - p) * (2.0 / 3 - t) * 6
                else -> p
            }
        }
        val (nr, ng, nb) = if (s == 0.0) {
            Triple(l, l, l)
        } else {
            val q = if (l < 0.5) l * (1 + s) else l + s - l * s
            val p = 2 * l - q
            Triple(hue(p, q, h + 1.0 / 3), hue(p, q, h), hue(p, q, h - 1.0 / 3))
        }
        fun c(x: Double) = (x * 255).roundToInt().coerceIn(0, 255)
        return (c(nr) shl 16) or (c(ng) shl 8) or c(nb)
    }

    /** The default Office theme, for workbooks that carry none. */
    val DEFAULT_THEME = listOf(
        0x000000, 0xFFFFFF, 0x44546A, 0xE7E6E6, 0x4472C4, 0xED7D31,
        0xA5A5A5, 0xFFC000, 0x5B9BD5, 0x70AD47, 0x0563C1, 0x954F72,
    )

    private val INDEXED = listOf(
        0x000000, 0xFFFFFF, 0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF00FF, 0x00FFFF,
        0x000000, 0xFFFFFF, 0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF00FF, 0x00FFFF,
        0x800000, 0x008000, 0x000080, 0x808000, 0x800080, 0x008080, 0xC0C0C0, 0x808080,
        0x9999FF, 0x993366, 0xFFFFCC, 0xCCFFFF, 0x660066, 0xFF8080, 0x0066CC, 0xCCCCFF,
        0x000080, 0xFF00FF, 0xFFFF00, 0x00FFFF, 0x800080, 0x800000, 0x008080, 0x0000FF,
        0x00CCFF, 0xCCFFFF, 0xCCFFCC, 0xFFFF99, 0x99CCFF, 0xFF99CC, 0xCC99FF, 0xFFCC99,
        0x3366FF, 0x33CCCC, 0x99CC00, 0xFFCC00, 0xFF9900, 0xFF6600, 0x666699, 0x969696,
        0x003366, 0x339966, 0x003300, 0x333300, 0x993300, 0x993366, 0x333399, 0x333333,
    )
}
