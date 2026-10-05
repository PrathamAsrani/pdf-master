package app.pdfmaster.feature.scan

import kotlin.math.abs

/**
 * Zoom arithmetic for the camera, kept apart from CameraX so it is tested.
 *
 * A phone reports its zoom range as ratios: 1× is the main lens, below 1× is
 * an ultra-wide where there is one, and the top is digital past whatever
 * optical lenses exist. Pinching multiplies the current ratio; the chips jump
 * to the steps people expect from the system camera.
 */
internal object CameraZoom {

    /** A pinch's scale applied to [current], held inside the camera's range. */
    fun pinch(current: Float, scale: Float, min: Float, max: Float): Float {
        if (!scale.isFinite() || scale <= 0f) return current.coerceIn(min, max)
        return (current * scale).coerceIn(min, max)
    }

    /**
     * The quick-zoom chips: 0.5× only on a phone with an ultra-wide, 1× always,
     * 2× and 5× only where the camera reaches them — a chip that does nothing
     * is worse than no chip.
     */
    fun presets(min: Float, max: Float): List<Float> = buildList {
        if (min <= ULTRA_WIDE + EPSILON) add(ULTRA_WIDE) else if (min < 1f - EPSILON) add(min)
        add(1f)
        if (max >= 2f - EPSILON) add(2f)
        if (max >= 5f - EPSILON) add(5f)
    }

    /** Which chip to light up: the one the ratio is at, if any. */
    fun selectedPreset(ratio: Float, presets: List<Float>): Float? =
        presets.firstOrNull { abs(it - ratio) < 0.05f }

    /** "1×", "2.5×", "0.6×" — one decimal only when it says something. */
    fun label(ratio: Float): String {
        val tenths = Math.round(ratio * 10f)
        return if (tenths % 10 == 0) "${tenths / 10}×" else "${tenths / 10}.${tenths % 10}×"
    }

    private const val ULTRA_WIDE = 0.5f
    private const val EPSILON = 0.01f
}
