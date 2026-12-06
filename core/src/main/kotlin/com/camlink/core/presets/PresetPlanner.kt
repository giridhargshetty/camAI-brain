package com.camlink.core.presets

import com.camlink.core.camera.CameraState
import com.camlink.core.exposure.Exposure
import com.camlink.core.exposure.Planner
import com.camlink.core.rules.Change
import com.camlink.core.rules.RuleEngine

data class PresetPlan(
    val ev100: Double,
    val changes: List<Change>,
    val notes: List<String>,
    /** Human summary like "f/5.6 1/250 ISO 400". */
    val summary: String,
)

/**
 * Turns "this look" + "this much light" into camera settings.
 * The light comes from a metering shot ([Planner.meteredEv100]).
 */
object PresetPlanner {
    fun plan(preset: Preset, ev100: Double, cam: CameraState): PresetPlan {
        val notes = ArrayList<String>()
        val changes = ArrayList<Change>()
        notes += "Scene measured at EV ${"%.1f".format(ev100)} (ISO 100)  — ${describeLight(ev100)}"

        // White balance and focus mode: only if the camera offers the value.
        cam.whiteBalance?.let { s ->
            val want = preset.whiteBalance.raw
            if (want in s.allowed && s.raw != want && s.writable) changes += Change(s, want, "White balance → ${preset.whiteBalance.label}")
        }
        Checklist.driveValueToSet(preset, cam)?.let { v ->
            changes += Change(cam.driveMode!!, v, "Release mode → ${preset.drive.label}")
        }
        cam.focusMode?.let { s ->
            val want = preset.focusMode.raw
            if (want in s.allowed && s.raw != want && s.writable) changes += Change(s, want, "Focus → ${preset.focusMode.label}")
        }

        val fS = cam.fNumber
        val fRaw = fS?.let { Presets.chooseAperture(preset, it.allowed) }
        if (fS != null && fRaw != null && fRaw != fS.raw && fS.writable)
            changes += Change(fS, fRaw, "Aperture ${Exposure.formatFNumber(fS.raw)} → ${Exposure.formatFNumber(fRaw)}")
        val f = Exposure.fNumber(fRaw ?: fS?.raw ?: 560)

        if (!cam.isManual) {
            notes += "Camera is in ${cam.modeName} mode, so only aperture/white balance/focus were set. Turn the dial to M for full control"
            return PresetPlan(ev100, changes, notes, Exposure.formatFNumber(fRaw ?: 560) + " (camera picks shutter/ISO)")
        }

        val shutterS = cam.shutter
        val isoS = cam.iso
        if (shutterS == null || isoS == null) {
            notes += "Camera did not report shutter/ISO options"
            return PresetPlan(ev100, changes, notes, Exposure.formatFNumber(fRaw ?: 560))
        }
        val alloc = Planner.allocate(Planner.gainFor(ev100, f), shutterS.allowed, isoS.allowed, preset.minShutterSec, preset.maxIso, preset.fastestShutterSec)
        if (alloc == null) {
            notes += "No usable shutter/ISO values"
            return PresetPlan(ev100, changes, notes, Exposure.formatFNumber(fRaw ?: 560))
        }
        notes += alloc.notes
        changes += RuleEngine.manualChanges(cam, alloc.shutterRaw, alloc.iso)
        val summary = "${Exposure.formatFNumber(fRaw ?: 560)}  ${Exposure.formatShutterRaw(alloc.shutterRaw)}  ISO ${alloc.iso}"
        return PresetPlan(ev100, changes, notes, summary)
    }

    /**
     * Scene brightness from the camera's own exposure meter, without taking a photo.
     * Works in M mode only, while the meter is active. The meter value is the exposure indicator:
     * positive means the current settings would overexpose, so the scene is brighter than they assume.
     * (Sign follows Nikon's indicator; not yet confirmed on a D5600. The first real shot corrects any error.)
     * Returns null when unavailable or pinned at the end of the scale.
     */
    fun meterEv100(cam: CameraState, sign: Double = 1.0): Double? {
        val m = cam.meterEv ?: return null
        if (!cam.isManual || kotlin.math.abs(m) >= 2.9) return null
        val f = cam.fNumber?.raw?.let(Exposure::fNumber) ?: return null
        val t = cam.shutter?.raw?.let(Exposure::shutterSeconds) ?: return null
        val iso = cam.iso?.raw?.toDouble()?.takeIf { it > 0 } ?: return null
        return Exposure.log2(f * f / t) - Exposure.log2(iso / 100.0) + m * sign
    }

    fun describeLight(ev100: Double): String = when {
        ev100 >= 14 -> "bright sun"
        ev100 >= 12 -> "hazy sun / open shade"
        ev100 >= 10 -> "overcast or deep shade"
        ev100 >= 8 -> "bright indoor / sunset"
        ev100 >= 5 -> "indoor room light"
        ev100 >= 2 -> "dim indoor / evening street"
        else -> "night"
    }
}
