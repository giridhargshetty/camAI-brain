package com.camlink.core.rules

import com.camlink.core.analysis.ShotAnalysis
import com.camlink.core.camera.CameraState
import com.camlink.core.camera.Setting
import com.camlink.core.exposure.Exposure
import com.camlink.core.exposure.Planner
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** What "a better photo" means to you. All brightness targets are sRGB 0..1. */
data class Requirements(
    /** Brightness wanted on the face's skin. 0.55 suits medium skin; lower it for darker skin, raise it for a bright, airy look. */
    val faceTargetLuma: Double = 0.55,
    /** Brightness of the frame centre when no face is found (0.46 is about middle grey). */
    val sceneTargetLuma: Double = 0.46,
    /** Slowest shutter speed allowed, in seconds. 1/125 freezes a posing model. */
    val minShutterSec: Double = 1.0 / 125,
    val maxIso: Long = 3200,
    /** Fastest shutter allowed (flash sync), in seconds. Null = no limit. */
    val fastestShutterSec: Double? = null,
    /** Don't brighten a shot that already has more than [maxClippedFraction] of blown-out pixels. */
    val protectHighlights: Boolean = true,
    val maxClippedFraction: Double = 0.01,
    /**
     * Portraits: when the photo is segmented, only blown-out pixels on the person count.
     * A blown-out sky behind a backlit model is accepted, so the face can be exposed properly.
     */
    val ignoreBackgroundClipping: Boolean = true,
    /** Expose for the background (e.g. the sky in a silhouette) instead of the face or centre. */
    val meterBackground: Boolean = false,
    /** Ignore errors smaller than this, so the settings don't keep changing over noise. */
    val deadbandStops: Double = 1.0 / 3,
    /** Largest change made after one shot. */
    val maxStepStops: Double = 2.0,
    /** Apply changes to the camera automatically, or only suggest them. */
    val autoApply: Boolean = true,
)

/** Exposure that produced the photo, read from its EXIF. Null fields fall back to the camera's current values. */
data class ShotExposure(val exposureSec: Double?, val fNumber: Double?, val iso: Long?)

data class Change(val setting: Setting, val newRaw: Long, val label: String)

data class Decision(
    /** Exposure change wanted for the next shot, in stops (+ = brighter). */
    val correctionStops: Double,
    val changes: List<Change>,
    val notes: List<String>,
)

object RuleEngine {
    private const val SIXTH = 1.0 / 6

    fun decide(a: ShotAnalysis, shot: ShotExposure, cam: CameraState, req: Requirements): Decision {
        val notes = ArrayList<String>()

        // 1. How far off was the brightness of what matters?
        val (measured, target, what) = when {
            req.meterBackground -> Triple(a.backgroundMeanLuma ?: a.meanLuma, req.sceneTargetLuma, if (a.backgroundMeanLuma != null) "background" else "whole frame")
            a.faceMeanLuma != null -> Triple(a.faceMeanLuma, req.faceTargetLuma, "face")
            else -> Triple(a.centerMeanLuma, req.sceneTargetLuma, "centre (no face found)")
        }

        var stops = Exposure.log2(Exposure.srgbToLinear(target) / Exposure.srgbToLinear(measured.coerceAtLeast(0.01)))
        notes += "Measured $what at ${pct(measured)}, target ${pct(target)} → ${Exposure.formatStops(stops)}"

        // 2. Highlight protection.
        val subjectOnly = a.faceMeanLuma != null && req.ignoreBackgroundClipping && a.subjectClippedFraction != null
        val clipped = if (subjectOnly) a.subjectClippedFraction!! else a.clippedFraction
        if (req.protectHighlights && clipped > req.maxClippedFraction) {
            if (a.faceMeanLuma == null || req.meterBackground) {
                stops = minOf(stops, -1.0 / 3)
                notes += "${pct(clipped)} of the frame is blown out: darkening"
            } else if (stops > 0) {
                stops = 0.0
                notes += "${pct(clipped)} of ${if (subjectOnly) "the person" else "the frame"} is blown out: not brightening further"
            }
        } else if (subjectOnly && a.clippedFraction > req.maxClippedFraction && stops > 0) {
            notes += "Background is blown out (${pct(a.clippedFraction)} of frame) but the face isn't: exposing for the face"
        }

        // 3. Damp: clamp the step, round to 1/3 stop, ignore small errors.
        stops = stops.coerceIn(-req.maxStepStops, req.maxStepStops)
        stops = (stops * 3).roundToInt() / 3.0
        if (abs(stops) < req.deadbandStops - 1e-9) {
            if (stops != 0.0) notes += "Within ±${"%.1f".format(req.deadbandStops)} EV of target: no exposure change"
            stops = 0.0
        }

        val changes = if (cam.isManual) planManual(stops, shot, cam, req, notes) else planAuto(stops, shot, cam, req, notes)
        return Decision(stops, changes, notes)
    }

    /** M mode: the app owns shutter and ISO. Aperture stays where you set it (it's a creative choice). */
    private fun planManual(stops: Double, shot: ShotExposure, cam: CameraState, req: Requirements, notes: MutableList<String>): List<Change> {
        val shutterS = cam.shutter
        val isoS = cam.iso
        if (shutterS == null || isoS == null || shutterS.allowed.isEmpty() || isoS.allowed.isEmpty()) {
            notes += "Camera did not report shutter/ISO options; can't adjust"
            return emptyList()
        }
        val t0 = shot.exposureSec ?: Exposure.shutterSeconds(shutterS.raw) ?: return emptyList<Change>().also { notes += "Shutter is on Bulb; not adjusting" }
        val iso0 = (shot.iso ?: isoS.raw).toDouble()
        val wantedGain = Exposure.log2(t0 * iso0) + stops

        val alloc = Planner.allocate(wantedGain, shutterS.allowed, isoS.allowed, req.minShutterSec, req.maxIso, req.fastestShutterSec)
            ?: return emptyList<Change>().also { notes += "No ISO value within your max ISO ${req.maxIso}" }
        notes += alloc.notes
        return manualChanges(cam, alloc.shutterRaw, alloc.iso)
    }

    fun manualChanges(cam: CameraState, shutterRaw: Long, iso: Long): List<Change> {
        val out = ArrayList<Change>()
        cam.shutter?.let { if (shutterRaw != it.raw) out += Change(it, shutterRaw, "Shutter ${Exposure.formatShutterRaw(it.raw)} → ${Exposure.formatShutterRaw(shutterRaw)}") }
        cam.iso?.let { if (iso != it.raw) out += Change(it, iso, "ISO ${it.raw} → $iso") }
        return out
    }

    /** A/S/P mode: the camera owns exposure, so the app steers it with exposure compensation. */
    private fun planAuto(stops: Double, shot: ShotExposure, cam: CameraState, req: Requirements, notes: MutableList<String>): List<Change> {
        shot.exposureSec?.let {
            if (it > req.minShutterSec * 2.0.pow(SIXTH))
                notes += "Shutter was ${Exposure.formatShutter(it)}, slower than your ${Exposure.formatShutter(req.minShutterSec)} minimum. " +
                    "In ${cam.modeName} mode the camera picks the shutter: turn the dial to M so the app can control it, or set Auto ISO's minimum shutter speed on the camera"
        }
        shot.iso?.let { if (it > req.maxIso) notes += "ISO $it is above your max ${req.maxIso}" }

        if (stops == 0.0) return emptyList()
        val ev = cam.evComp
        if (ev == null || ev.allowed.isEmpty() || !ev.writable) {
            notes += "Exposure compensation isn't available in ${cam.modeName} mode"
            return emptyList()
        }
        val wanted = Exposure.evComp(ev.raw) + stops
        val newRaw = Exposure.closest(ev.allowed.filter { abs(Exposure.evComp(it)) <= 3.0 + 1e-9 }.ifEmpty { ev.allowed }, wanted) { Exposure.evComp(it) }
            ?: return emptyList()
        if (newRaw == ev.raw) {
            notes += "Exposure compensation is already at its limit"
            return emptyList()
        }
        return listOf(Change(ev, newRaw, "Exposure comp ${Exposure.formatEv(ev.raw)} → ${Exposure.formatEv(newRaw)}"))
    }

    private fun pct(v: Double) = "${(v * 100).roundToInt()}%"
}
