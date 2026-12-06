package com.camlink.core.exposure

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToLong

/** Conversions between PTP raw values and real exposure units. */
object Exposure {
    /** PTP ExposureTime is in units of 1/10000 s. Values near 0xFFFFFFFF are Bulb/Time. */
    fun shutterSeconds(raw: Long): Double? = if (raw <= 0 || raw >= 0xFFFF0000L) null else raw / 10_000.0
    fun shutterRaw(seconds: Double): Long = (seconds * 10_000).roundToLong()

    fun fNumber(raw: Long): Double = raw / 100.0
    fun evComp(raw: Long): Double = raw / 1000.0

    fun log2(x: Double): Double = ln(x) / ln(2.0)

    /** Standard 1/3-stop shutter speeds, used when the camera reports a range instead of a list. */
    val THIRD_STOP_SHUTTERS: List<Double> = listOf(
        30.0, 25.0, 20.0, 15.0, 13.0, 10.0, 8.0, 6.0, 5.0, 4.0, 3.0, 2.5, 2.0, 1.6, 1.3, 1.0,
        1 / 1.3, 1 / 1.6, 0.5, 0.4, 1 / 3.0, 0.25, 0.2, 1 / 6.0, 0.125, 0.1, 1 / 13.0, 1 / 15.0, 0.05,
        0.04, 1 / 30.0, 0.025, 0.02, 1 / 60.0, 0.0125, 0.01, 0.008, 1 / 160.0, 0.005, 0.004, 1 / 320.0,
        0.0025, 0.002, 1 / 640.0, 0.00125, 0.001, 0.0008, 1 / 1600.0, 0.0005, 0.0004, 1 / 3200.0, 0.00025,
    )

    fun formatShutter(seconds: Double?): String {
        if (seconds == null) return "Bulb"
        if (seconds >= 0.3) {
            val s = if (abs(seconds - seconds.roundToLong()) < 0.05) seconds.roundToLong().toString() else "%.1f".format(seconds)
            return "$s\""
        }
        return "1/${(1 / seconds).roundToLong()}"
    }

    fun formatShutterRaw(raw: Long) = formatShutter(shutterSeconds(raw))
    fun formatFNumber(raw: Long) = "f/%.1f".format(fNumber(raw)).replace(".0", "")
    fun formatEv(raw: Long): String = "%+.1f".format(evComp(raw)).let { if (it == "-0.0") "+0.0" else it }

    fun formatStops(stops: Double): String = "%+.1f EV".format(stops)

    fun programModeName(raw: Long): String = when (raw) {
        1L -> "M"
        2L -> "P"
        3L -> "A"
        4L -> "S"
        else -> if (raw >= 0x8000) "Auto/Scene" else "Mode $raw"
    }

    /** Index of the allowed value closest to [target] according to [metric]. */
    fun <T> closest(values: List<T>, target: Double, metric: (T) -> Double): T? =
        values.minByOrNull { abs(metric(it) - target) }

    /** sRGB-encoded value (0..1) to linear light. */
    fun linearToSrgb(v: Double): Double {
        val c = v.coerceIn(0.0, 1.0)
        return if (c <= 0.0031308) c * 12.92 else 1.055 * Math.pow(c, 1 / 2.4) - 0.055
    }

    fun srgbToLinear(v: Double): Double {
        val c = v.coerceIn(0.0, 1.0)
        return if (c <= 0.04045) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
    }
}
