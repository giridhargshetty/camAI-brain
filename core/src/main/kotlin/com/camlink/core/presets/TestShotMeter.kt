package com.camlink.core.presets

import com.camlink.core.camera.CameraState
import com.camlink.core.exposure.Exposure
import com.camlink.core.exposure.Planner
import kotlin.math.abs
import kotlin.math.sign

/**
 * Makes the test shot correctly exposed before it is taken, like the camera's Auto mode would:
 * in M mode, shutter and ISO are moved until the camera's own light meter reads about zero.
 * A well-exposed test shot has no blown or black areas, so the light is measured accurately.
 */
object TestShotMeter {
    /** Close enough to the camera's metered exposure. */
    const val TOLERANCE_STOPS = 0.34
    /** Slowest shutter for a handheld test shot. */
    const val SLOWEST_SEC = 1.0 / 30
    const val MAX_ISO = 6400L

    /**
     * Extra light needed, in stops. [sign] is the meter's direction: +1 means a positive reading
     * is overexposure (Nikon's indicator, the default assumption), −1 the opposite.
     */
    fun stopsNeeded(meterEv: Double, sign: Double): Double = -meterEv * sign

    /**
     * After a correction the meter should be nearer zero. If it moved further the same way, the
     * meter's sign is the other way round from what was assumed.
     */
    fun signLooksInverted(before: Double, after: Double): Boolean =
        abs(before) >= TOLERANCE_STOPS && sign(before) == sign(after) && abs(after) > abs(before) + 0.3

    /** Shutter and ISO giving [stops] more light than now, or null if the camera can't report them. */
    fun settingsFor(cam: CameraState, stops: Double): Planner.Allocation? {
        val shutter = cam.shutter ?: return null
        val iso = cam.iso ?: return null
        val t = Exposure.shutterSeconds(shutter.raw) ?: return null
        val gainNow = Exposure.log2(t * iso.raw)
        return Planner.allocate(gainNow + stops, shutter.allowed, iso.allowed, SLOWEST_SEC, MAX_ISO)
    }
}
