package com.camlink.core.presets

import com.camlink.core.camera.LensInfo
import com.camlink.core.exposure.Exposure
import kotlin.math.roundToInt

enum class Severity { INFO, WARN }

data class LensAdvice(val severity: Severity, val title: String, val message: String)

/**
 * Says when the attached lens can't produce the chosen look, by how much, and what to do about it.
 */
object LensAdvisor {
    private const val PRIMES = "An AF-S DX 35mm f/1.8G or AF-S 50mm f/1.8G autofocuses on the D5600 and gets much closer."

    /**
     * @param refBlurDiameterMm physical aperture diameter of the reference photo (actual focal ÷ f-number), when known.
     */
    fun check(p: Preset, lensOrNull: LensInfo?, refBlurDiameterMm: Double? = p.refBlurDiameterMm): List<LensAdvice> {
        val out = ArrayList<LensAdvice>()
        val lens = lensOrNull ?: Checklist.KIT_LENS
        val assumed = if (lensOrNull == null) " (assuming the 18–55mm kit lens)" else ""

        // 1. Focal reach (reference photos).
        (p.focal as? FocalIntent.Exactly)?.let { f ->
            val mm = f.mm
            val ff = (mm * Presets.DX_CROP).roundToInt()
            when {
                mm > lens.maxFocalMm * 1.05 -> out += LensAdvice(
                    Severity.WARN, "Lens can't zoom in far enough",
                    "The reference framing needs about ${mm.roundToInt()}mm on your camera (${ff}mm full-frame). " +
                        "Your ${lens.label}$assumed stops at ${lens.maxFocalMm.roundToInt()}mm. Zoom fully in and step closer " +
                        "(the background will look wider than in the reference), or crop afterwards.",
                )
                mm < lens.minFocalMm * 0.95 -> out += LensAdvice(
                    Severity.WARN, "Lens can't go wide enough",
                    "The reference framing needs about ${mm.roundToInt()}mm (${ff}mm full-frame). " +
                        "Your lens$assumed starts at ${lens.minFocalMm.roundToInt()}mm. Step back, or shoot several frames for a panorama.",
                )
            }
        }

        // 2. Aperture: light and background blur.
        val ideal = p.idealF ?: return out
        val focal = when (val f = p.focal) {
            FocalIntent.Tele, FocalIntent.Any -> lens.maxFocalMm
            FocalIntent.Wide -> lens.minFocalMm
            is FocalIntent.Exactly -> f.mm.coerceIn(lens.minFocalMm, lens.maxFocalMm)
        }
        val lensF = lens.widestApertureAt(focal) ?: return out
        val stops = 2 * Exposure.log2(lensF / ideal)
        if (stops < 0.66) return out

        val isReference = p.fromReference
        val blurPart = refBlurDiameterMm?.let { ref ->
            val ours = focal / lensF
            val pct = (100 * ours / ref).roundToInt().coerceAtMost(100)
            " At the same framing you'll get roughly $pct% of the reference's background blur."
        } ?: ""
        out += LensAdvice(
            if (isReference || stops >= 2) Severity.WARN else Severity.INFO,
            "Lens is slower than this look wants",
            "This look is usually shot at f/${fmt(ideal)}. Your lens$assumed opens to f/${fmt(lensF)} at ${focal.roundToInt()}mm: " +
                "${"%.1f".format(stops)} stops less light and less background blur.$blurPart " +
                "To make the most of it: zoom to ${lens.maxFocalMm.roundToInt()}mm, get close to the subject, and put as much distance as you can behind them. $PRIMES",
        )
        return out
    }

    private fun fmt(f: Double) = "%.1f".format(f).removeSuffix(".0")
}
