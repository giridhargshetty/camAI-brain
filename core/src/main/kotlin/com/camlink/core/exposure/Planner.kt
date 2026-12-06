package com.camlink.core.exposure

import com.camlink.core.analysis.ShotAnalysis
import kotlin.math.abs
import kotlin.math.pow

/** A concrete aperture / shutter / ISO combination, in raw PTP values plus real units. */
data class Triple3(val fRaw: Long, val shutterRaw: Long, val iso: Long) {
    val f: Double get() = Exposure.fNumber(fRaw)
    val shutterSec: Double get() = Exposure.shutterSeconds(shutterRaw) ?: 0.0
    /** EV at ISO 100 this combination is correct for. */
    val ev100: Double get() = Exposure.log2(f * f / shutterSec) - Exposure.log2(iso / 100.0)
    override fun toString() = "${Exposure.formatFNumber(fRaw)} ${Exposure.formatShutter(shutterSec)} ISO $iso"
}

object Planner {
    private val SIXTH = 1.0 / 6

    /**
     * Scene brightness measured from a test shot: the EV100 that would have put the
     * metered area (face, or frame centre) exactly on [targetLuma].
     */
    fun meteredEv100(
        shotF: Double, shotSec: Double, shotIso: Double,
        measuredLuma: Double, targetLuma: Double,
    ): Double {
        val settingsEv = Exposure.log2(shotF * shotF / shotSec) - Exposure.log2(shotIso / 100.0)
        val brighterBy = Exposure.log2(Exposure.srgbToLinear(targetLuma) / Exposure.srgbToLinear(measuredLuma.coerceAtLeast(0.01)))
        // Needing the photo brighter means the scene is darker → lower EV.
        return settingsEv - brighterBy
    }

    fun meteredEv100(
        a: ShotAnalysis, shotF: Double, shotSec: Double, shotIso: Double,
        faceTarget: Double, sceneTarget: Double, meterFace: Boolean, meterBackground: Boolean = false,
    ): Double {
        if (meterBackground) return meteredEv100(shotF, shotSec, shotIso, a.backgroundMeanLuma ?: a.meanLuma, sceneTarget)
        val useFace = meterFace && a.faceMeanLuma != null
        val measured = if (useFace) a.faceMeanLuma!! else a.centerMeanLuma
        return meteredEv100(shotF, shotSec, shotIso, measured, if (useFace) faceTarget else sceneTarget)
    }

    data class Allocation(val shutterRaw: Long, val iso: Long, val notes: List<String>)

    /**
     * Picks shutter and ISO for a fixed aperture so that log2(t × ISO) ≈ [gainLog2]:
     * lowest ISO first, while the shutter stays at or faster than [minShutterSec].
     */
    fun allocate(
        gainLog2: Double,
        shutterRaws: List<Long>,
        isoValues: List<Long>,
        minShutterSec: Double,
        maxIso: Long,
        /** Fastest shutter allowed, e.g. the flash sync speed. Null = no limit. */
        fastestSec: Double? = null,
    ): Allocation? {
        val shutters = shutterRaws.mapNotNull { r -> Exposure.shutterSeconds(r)?.let { r to it } }
            .filter { fastestSec == null || it.second >= fastestSec * 0.99 }
        val isos = isoValues.filter { it in 50..maxIso }.sorted()
        if (shutters.isEmpty() || isos.isEmpty()) return null
        val notes = ArrayList<String>()
        val limit = minShutterSec * 2.0.pow(SIXTH)
        val fastest = shutters.minOf { it.second }
        fun best(sec: Double) = shutters.minBy { abs(Exposure.log2(it.second / sec)) }

        for (iso in isos) {
            val s = best(2.0.pow(gainLog2) / iso)
            if (s.second <= limit) {
                val over = Exposure.log2(s.second * iso) - gainLog2
                if (iso == isos.first() && abs(s.second - fastest) < 1e-12 && over > 0.5)
                    notes += "Too much light: ${"%.1f".format(over)} EV over even at ISO $iso and ${Exposure.formatShutter(fastest)}. Use a smaller aperture or an ND filter"
                return Allocation(s.first, iso, notes)
            }
        }
        val iso = isos.last()
        val s = best(minShutterSec)
        val shortBy = gainLog2 - Exposure.log2(s.second * iso)
        notes += "Not enough light: at ISO $iso and ${Exposure.formatShutter(s.second)} the shot will be ${"%.1f".format(shortBy)} EV dark. Open the aperture, add light, or raise max ISO"
        return Allocation(s.first, iso, notes)
    }

    /** Shutter × ISO gain needed for [ev100] at aperture [f]. */
    fun gainFor(ev100: Double, f: Double): Double = Exposure.log2(f * f) - ev100 + Exposure.log2(100.0)
}
