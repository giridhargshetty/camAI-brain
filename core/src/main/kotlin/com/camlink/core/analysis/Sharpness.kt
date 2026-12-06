package com.camlink.core.analysis

import kotlin.math.abs

/** Where the photo is sharpest, compared with the face. */
data class FocusMeasure(
    /** Mean edge strength (absolute Laplacian) inside the face. */
    val faceSharpness: Double?,
    /** Sharpest tile of the frame that doesn't overlap the face. */
    val sharpestTile: Box,
    val sharpestValue: Double,
) {
    /** Face sharpness ÷ sharpest other area. Well below 1 = something else is in focus. */
    val faceRatio: Double? get() = faceSharpness?.let { if (sharpestValue > 0) it / sharpestValue else null }
}

object Sharpness {
    private const val GRID = 6

    /**
     * Edge strength per area, from a 4-neighbour Laplacian on luma. Comparing areas within one photo
     * cancels out lighting and contrast differences between photos.
     */
    fun measure(luma: ByteArray, w: Int, h: Int, face: Box?): FocusMeasure {
        fun sharp(b: Box): Double {
            var s = 0L; var n = 0
            for (y in maxOf(1, b.top) until minOf(h - 1, b.bottom)) {
                val row = y * w
                for (x in maxOf(1, b.left) until minOf(w - 1, b.right)) {
                    val c = luma[row + x].toInt() and 0xFF
                    val lap = 4 * c - (luma[row + x - 1].toInt() and 0xFF) - (luma[row + x + 1].toInt() and 0xFF) -
                        (luma[row - w + x].toInt() and 0xFF) - (luma[row + w + x].toInt() and 0xFF)
                    s += abs(lap); n++
                }
            }
            return if (n == 0) 0.0 else s.toDouble() / n
        }
        // Inner part of the face: eyes, brows, nose and mouth carry the detail that shows focus.
        val inner = face?.let {
            val dx = it.width / 6; val dy = it.height / 8
            Box(it.left + dx, it.top + dy, it.right - dx, it.bottom - dy)
        }
        var best = Box(0, 0, w, h)
        var bestV = -1.0
        for (gy in 0 until GRID) for (gx in 0 until GRID) {
            val t = Box(gx * w / GRID, gy * h / GRID, (gx + 1) * w / GRID, (gy + 1) * h / GRID)
            if (face != null && t.overlaps(face)) continue
            val v = sharp(t)
            if (v > bestV) { bestV = v; best = t }
        }
        return FocusMeasure(inner?.takeIf { it.width > 4 && it.height > 4 }?.let(::sharp), best, maxOf(0.0, bestV))
    }

    private fun Box.overlaps(o: Box) = left < o.right && o.left < right && top < o.bottom && o.top < bottom
}
