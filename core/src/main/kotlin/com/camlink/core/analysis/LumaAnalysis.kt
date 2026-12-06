package com.camlink.core.analysis

/** Pixel box, right/bottom exclusive. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/** Per-pixel labels of MediaPipe's selfie_multiclass_256x256 segmenter (checked on test portraits). */
object SegLabel {
    const val BACKGROUND = 0
    const val HAIR = 1
    const val BODY_SKIN = 2
    const val FACE_SKIN = 3
    const val CLOTHES = 4
    const val OTHER = 5
}

/** Where the face is, from MediaPipe Face Landmarker. [splitX] is the nose line, splitting the face into image-left and image-right halves. */
data class FaceGeometry(val box: Box, val splitX: Int)

/** Brightness measurements of one photo. Luma values are sRGB-encoded, 0..1. */
data class ShotAnalysis(
    val width: Int,
    val height: Int,
    val face: Box?,
    /** Face brightness: skin pixels only when segmentation is available, else the face box. */
    val faceMeanLuma: Double?,
    val centerMeanLuma: Double,
    val meanLuma: Double,
    /** Fraction of pixels at or near pure white (blown highlights). */
    val clippedFraction: Double,
    /** Fraction of pixels at or near pure black. */
    val crushedFraction: Double,
    // ---- Only with segmentation (MediaPipe) ----
    /** Skin on the image-left / image-right half of the face. */
    val faceLeftLuma: Double? = null,
    val faceRightLuma: Double? = null,
    /** Person (hair, skin, clothes) vs everything else. */
    val subjectMeanLuma: Double? = null,
    val backgroundMeanLuma: Double? = null,
    val subjectFraction: Double? = null,
    /** Blown-out fraction of the person's pixels only. */
    val subjectClippedFraction: Double? = null,
    val segmented: Boolean = false,
)

object LumaAnalyzer {
    private const val CLIP_LEVEL = 250
    private const val CRUSH_LEVEL = 5
    /** Fewer skin pixels than this and the face-box average is used instead. */
    private const val MIN_SKIN_PIXELS = 50
    /** Less of the frame than this labelled as person: treat segmentation as "no person". */
    private const val MIN_SUBJECT_FRACTION = 0.005

    /**
     * @param luma one byte per pixel (unsigned, 0..255, sRGB-encoded), row-major.
     * @param face the subject's face box, or null if none was found.
     * @param labels optional [SegLabel] per pixel, same size as [luma].
     * @param faceSplitX optional nose line x, for left/right light balance.
     */
    fun analyze(
        luma: ByteArray, width: Int, height: Int, face: Box?,
        labels: ByteArray? = null, faceSplitX: Int? = null,
    ): ShotAnalysis {
        val n = width * height
        require(luma.size >= n) { "luma buffer too small" }
        require(labels == null || labels.size >= n) { "labels buffer too small" }
        var sum = 0L
        var clipped = 0
        var crushed = 0
        var subjSum = 0L; var subjN = 0; var subjClipped = 0
        var bgSum = 0L; var bgN = 0
        for (i in 0 until n) {
            val v = luma[i].toInt() and 0xFF
            sum += v
            if (v >= CLIP_LEVEL) clipped++
            if (v <= CRUSH_LEVEL) crushed++
            if (labels != null) {
                if (labels[i].toInt() == SegLabel.BACKGROUND) { bgSum += v; bgN++ }
                else { subjSum += v; subjN++; if (v >= CLIP_LEVEL) subjClipped++ }
            }
        }
        val center = Box(width / 4, height / 4, width * 3 / 4, height * 3 / 4)
        val f = face?.let {
            Box(it.left.coerceIn(0, width), it.top.coerceIn(0, height), it.right.coerceIn(0, width), it.bottom.coerceIn(0, height))
        }?.takeIf { it.width > 0 && it.height > 0 }

        // Face: skin pixels inside the face box (excludes hair, eyes' surroundings, background).
        var faceLuma = f?.let { mean(luma, width, it) }
        var left: Double? = null
        var right: Double? = null
        if (f != null && labels != null) {
            val split = (faceSplitX ?: (f.left + f.right) / 2).coerceIn(f.left, f.right)
            var s = 0L; var c = 0; var ls = 0L; var lc = 0; var rs = 0L; var rc = 0
            for (y in f.top until f.bottom) {
                val row = y * width
                for (x in f.left until f.right) {
                    if (labels[row + x].toInt() != SegLabel.FACE_SKIN) continue
                    val v = luma[row + x].toInt() and 0xFF
                    s += v; c++
                    if (x < split) { ls += v; lc++ } else { rs += v; rc++ }
                }
            }
            if (c >= MIN_SKIN_PIXELS) faceLuma = s.toDouble() / c / 255.0
            if (lc >= MIN_SKIN_PIXELS / 2 && rc >= MIN_SKIN_PIXELS / 2) {
                left = ls.toDouble() / lc / 255.0
                right = rs.toDouble() / rc / 255.0
            }
        }

        val subjFrac = if (labels != null) subjN.toDouble() / n else null
        val hasSubject = subjFrac != null && subjFrac >= MIN_SUBJECT_FRACTION && bgN > 0
        return ShotAnalysis(
            width = width,
            height = height,
            face = f,
            faceMeanLuma = faceLuma,
            centerMeanLuma = mean(luma, width, center),
            meanLuma = sum / n.toDouble() / 255.0,
            clippedFraction = clipped / n.toDouble(),
            crushedFraction = crushed / n.toDouble(),
            faceLeftLuma = left,
            faceRightLuma = right,
            subjectMeanLuma = if (hasSubject) subjSum.toDouble() / subjN / 255.0 else null,
            backgroundMeanLuma = if (hasSubject) bgSum.toDouble() / bgN / 255.0 else null,
            subjectFraction = subjFrac,
            subjectClippedFraction = if (hasSubject) subjClipped.toDouble() / subjN else null,
            segmented = labels != null,
        )
    }

    private fun mean(luma: ByteArray, width: Int, b: Box): Double {
        var s = 0L
        for (y in b.top until b.bottom) {
            val row = y * width
            for (x in b.left until b.right) s += luma[row + x].toInt() and 0xFF
        }
        return s.toDouble() / (b.width.toLong() * b.height) / 255.0
    }
}
