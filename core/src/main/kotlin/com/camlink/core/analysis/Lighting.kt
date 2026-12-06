package com.camlink.core.analysis

import com.camlink.core.exposure.Exposure
import kotlin.math.abs

enum class LightSide { LEFT, RIGHT }

/**
 * What the light is doing on the subject, in stops.
 * "Left/right" is the left/right of the frame as you see it on the camera screen.
 */
data class LightingReport(
    /** Background minus subject, in stops. Positive = background brighter (backlight). */
    val backgroundVsSubjectStops: Double?,
    /** Bright side minus shadow side of the face, in stops. */
    val sideStops: Double?,
    val brighterSide: LightSide?,
    val backlit: Boolean,
    /** Plain-language findings with what to do. */
    val advice: List<String>,
)

object LightingAnalyzer {
    const val BACKLIT_STOPS = 1.0
    const val STRONG_SIDE_STOPS = 1.0
    const val SOFT_SIDE_STOPS = 0.4

    private fun stops(a: Double, b: Double) =
        Exposure.log2(Exposure.srgbToLinear(a.coerceAtLeast(0.01)) / Exposure.srgbToLinear(b.coerceAtLeast(0.01)))

    fun assess(a: ShotAnalysis, portrait: Boolean): LightingReport {
        val advice = ArrayList<String>()
        val subject = a.faceMeanLuma ?: a.subjectMeanLuma
        val bg = a.backgroundMeanLuma
        val bgStops = if (subject != null && bg != null) stops(bg, subject) else null
        val backlit = bgStops != null && bgStops >= BACKLIT_STOPS

        if (bgStops != null && portrait) when {
            backlit -> advice += "Backlit: the background is ${f1(bgStops)} stops brighter than the face. " +
                "The app exposes for the face, so the background will go bright. To keep both, bounce light onto the face " +
                "with a reflector, or raise the flash for fill (flash compensation −1)."
            bgStops <= -2.0 -> advice += "Subject is ${f1(-bgStops)} stops brighter than the background: strong separation, the background will fall dark."
            bgStops <= -1.0 -> advice += "Subject is ${f1(-bgStops)} stops brighter than the background: good separation."
            else -> advice += "Subject and background are evenly lit (${signed(bgStops)} stops): the background will be as visible as the subject."
        }

        var side: Double? = null
        var brighter: LightSide? = null
        val l = a.faceLeftLuma
        val r = a.faceRightLuma
        if (l != null && r != null) {
            val s = stops(l, r)
            side = abs(s)
            brighter = if (s >= 0) LightSide.LEFT else LightSide.RIGHT
            val from = if (brighter == LightSide.LEFT) "left" else "right"
            val shadow = if (brighter == LightSide.LEFT) "right" else "left"
            if (portrait) advice += when {
                side >= STRONG_SIDE_STOPS -> "Strong side light from the $from of the frame: the $shadow side of the face is ${f1(side)} stops darker. " +
                    "For softer light, turn the model towards the light, or bounce light into the $shadow side with a reflector. Keep it if you want drama."
                side >= SOFT_SIDE_STOPS -> "Gentle light from the $from (${f1(side)} stops): flattering, gives the face shape."
                else -> "Even, front light on the face (${f1(side)} stops difference): safe but flat. Turning the model slightly adds shape."
            }
        }
        return LightingReport(bgStops, side, brighter, backlit, advice)
    }

    private fun f1(v: Double) = "%.1f".format(v)
    private fun signed(v: Double) = "%+.1f".format(v)
}
