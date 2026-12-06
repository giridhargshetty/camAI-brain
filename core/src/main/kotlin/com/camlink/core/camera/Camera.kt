package com.camlink.core.camera

import com.camlink.core.exposure.Exposure
import com.camlink.core.ptp.DeviceInfo
import com.camlink.core.ptp.ObjectInfo
import com.camlink.core.ptp.PropDesc
import com.camlink.core.ptp.PropForm
import com.camlink.core.ptp.PtpEvent
import com.camlink.core.ptp.PtpEventCode
import com.camlink.core.ptp.PtpException
import com.camlink.core.ptp.PtpOp
import com.camlink.core.ptp.PtpProp
import com.camlink.core.ptp.PtpSession

/** A camera setting as the camera reports it: raw value plus the values it currently accepts. */
data class Setting(val desc: PropDesc, val allowed: List<Long>) {
    val code: Int get() = desc.code
    val raw: Long get() = desc.current
    val writable: Boolean get() = desc.writable
}

/** Attached lens, from the camera's lens properties. */
data class LensInfo(
    val minFocalMm: Double,
    val maxFocalMm: Double,
    /** Widest aperture at the short and long end, e.g. 3.5 and 5.6 for an 18–55mm f/3.5–5.6. */
    val maxApertureAtMin: Double?,
    val maxApertureAtMax: Double?,
) {
    /** Widest aperture at [focalMm], interpolated like a variable-aperture zoom. */
    fun widestApertureAt(focalMm: Double): Double? {
        val a = maxApertureAtMin ?: return maxApertureAtMax
        val b = maxApertureAtMax ?: return a
        if (maxFocalMm <= minFocalMm) return a
        val t = ((focalMm - minFocalMm) / (maxFocalMm - minFocalMm)).coerceIn(0.0, 1.0)
        // Aperture changes roughly linearly in stops across the zoom range.
        return Math.pow(2.0, Exposure.log2(a) + t * (Exposure.log2(b) - Exposure.log2(a)))
    }

    val label: String get() {
        val fl = if (minFocalMm == maxFocalMm) "${minFocalMm.toInt()}mm" else "${minFocalMm.toInt()}–${maxFocalMm.toInt()}mm"
        val ap = listOfNotNull(maxApertureAtMin, maxApertureAtMax).distinct().joinToString("–") { "%.1f".format(it).removeSuffix(".0") }
        return if (ap.isEmpty()) fl else "$fl f/$ap"
    }
}

data class CameraState(
    val model: String,
    val programMode: Long?,
    val fNumber: Setting?,
    val shutter: Setting?,
    val iso: Setting?,
    val evComp: Setting?,
    val whiteBalance: Setting? = null,
    val focusMode: Setting? = null,
    val battery: Long?,
    /** Current zoom, mm. Null if the camera doesn't report it. */
    val focalLengthMm: Double? = null,
    val lens: LensInfo? = null,
    /** Built-in flash raised? Null if unknown. */
    val flashOpen: Boolean? = null,
    val driveMode: Setting? = null,
    /** Camera's exposure meter: how far the current settings are from its own metering, in EV. Null if unavailable. */
    val meterEv: Double? = null,
) {
    val modeName: String get() = programMode?.let { Exposure.programModeName(it) } ?: "?"
    val isManual: Boolean get() = programMode == 1L
}

sealed interface CameraEvent {
    data class NewObject(val handle: Long) : CameraEvent
    data object SettingsChanged : CameraEvent
    data object CaptureComplete : CameraEvent
}

data class DownloadedImage(val handle: Long, val info: ObjectInfo, val bytes: ByteArray)

/**
 * High-level camera control over a PTP session. Written against the Nikon D5600 but uses
 * standard PTP wherever the camera supports it.
 */
class Camera(private val session: PtpSession) {
    companion object {
        /** Handle Nikon uses for the photo held in camera memory. */
        const val NIKON_SDRAM_HANDLE = 0xFFFF0001L
    }

    lateinit var deviceInfo: DeviceInfo
        private set

    private val useNikonEvents: Boolean get() = PtpOp.NIKON_GET_EVENT in deviceInfo.operations

    fun connect(): DeviceInfo {
        deviceInfo = session.getDeviceInfo()
        session.open()
        // GetDeviceInfo can differ once a session is open (vendor ops get listed).
        deviceInfo = session.getDeviceInfo()
        // Drain events that queued up before we connected.
        if (useNikonEvents) runCatching { session.nikonGetEvents() }
        return deviceInfo
    }

    fun disconnect() = session.close()

    fun readState(): CameraState {
        fun setting(code: Int, fallbackAllowed: (PropDesc) -> List<Long> = { emptyList() }): Setting? {
            if (code !in deviceInfo.properties) return null
            val d = runCatching { session.getPropDesc(code) }.getOrNull() ?: return null
            val allowed = d.allowedValues().ifEmpty { fallbackAllowed(d) }
            return Setting(d, allowed)
        }
        val shutter = setting(PtpProp.EXPOSURE_TIME)?.let { s ->
            // Some cameras report shutter as a range in 1/10000 s; turn that into real 1/3-stop speeds.
            val f = s.desc.form
            if (f is PropForm.Range) {
                val list = Exposure.THIRD_STOP_SHUTTERS.map(Exposure::shutterRaw).filter { it in f.min..f.max }
                s.copy(allowed = list)
            } else s.copy(allowed = s.allowed.filter { Exposure.shutterSeconds(it) != null })
        }
        return CameraState(
            model = deviceInfo.model,
            programMode = runCatching { session.getPropDesc(PtpProp.EXPOSURE_PROGRAM_MODE).current }.getOrNull(),
            fNumber = setting(PtpProp.F_NUMBER),
            shutter = shutter,
            iso = setting(PtpProp.EXPOSURE_INDEX),
            evComp = setting(PtpProp.EXPOSURE_BIAS),
            whiteBalance = setting(PtpProp.WHITE_BALANCE),
            focusMode = setting(PtpProp.FOCUS_MODE),
            battery = runCatching { session.getPropDesc(PtpProp.BATTERY_LEVEL).current }.getOrNull(),
            focalLengthMm = value(PtpProp.FOCAL_LENGTH)?.let { it / 100.0 }?.takeIf { it > 0 },
            lens = readLens(),
            flashOpen = value(PtpProp.NIKON_FLASH_OPEN)?.let { it != 0L },
            driveMode = setting(PtpProp.STILL_CAPTURE_MODE),
            meterEv = value(PtpProp.NIKON_LIGHT_METER)?.let { it / 12.0 },
        )
    }

    private fun value(code: Int): Long? =
        if (code !in deviceInfo.properties) null else runCatching { session.getPropDesc(code).current }.getOrNull()

    private fun readLens(): LensInfo? {
        val min = value(PtpProp.NIKON_FOCAL_MIN)?.takeIf { it > 0 } ?: return null
        val max = value(PtpProp.NIKON_FOCAL_MAX)?.takeIf { it > 0 } ?: min
        return LensInfo(
            minOf(min, max) / 100.0, maxOf(min, max) / 100.0,
            value(PtpProp.NIKON_MAX_AP_AT_MIN_FOCAL)?.takeIf { it > 0 }?.let { it / 100.0 },
            value(PtpProp.NIKON_MAX_AP_AT_MAX_FOCAL)?.takeIf { it > 0 }?.let { it / 100.0 },
        )
    }

    /**
     * Tries to switch the exposure mode (1 = M, 2 = P). Cameras with a physical mode dial, like
     * the D5600, usually report this as read-only; then nothing happens and this returns false.
     */
    fun trySetProgramMode(mode: Long): Boolean = runCatching {
        if (PtpProp.EXPOSURE_PROGRAM_MODE !in deviceInfo.properties) return false
        val d = session.getPropDesc(PtpProp.EXPOSURE_PROGRAM_MODE)
        if (!d.writable) return false
        if (d.current == mode) return true
        val allowed = d.allowedValues()
        if (allowed.isNotEmpty() && mode !in allowed) return false
        session.setPropValue(PtpProp.EXPOSURE_PROGRAM_MODE, d.dataType, mode)
        session.getPropDesc(PtpProp.EXPOSURE_PROGRAM_MODE).current == mode
    }.getOrDefault(false)

    fun set(setting: Setting, value: Long) {
        if (!setting.writable) throw PtpException("This setting can't be changed in the current camera mode")
        session.setPropValue(setting.code, setting.desc.dataType, value)
    }

    /** Fires the shutter. The photo arrives later as a [CameraEvent.NewObject]. */
    fun capture() = session.initiateCapture()

    /** Returns the events since the last poll. Blocks up to [timeoutMs] only on cameras without Nikon GetEvent. */
    fun pollEvents(timeoutMs: Int = 200): List<CameraEvent> {
        val raw: List<PtpEvent> = if (useNikonEvents) session.nikonGetEvents()
            else listOfNotNull(session.readInterruptEvent(timeoutMs))
        return raw.mapNotNull { e ->
            when (e.code) {
                PtpEventCode.OBJECT_ADDED -> e.params.firstOrNull()?.let { CameraEvent.NewObject(it) }
                // Nikon: a shot fired from the app may be kept in camera memory instead of the card.
                PtpEventCode.NIKON_OBJECT_ADDED_IN_SDRAM -> CameraEvent.NewObject(e.params.firstOrNull()?.takeIf { it != 0L } ?: NIKON_SDRAM_HANDLE)
                PtpEventCode.DEVICE_PROP_CHANGED -> CameraEvent.SettingsChanged
                PtpEventCode.CAPTURE_COMPLETE -> CameraEvent.CaptureComplete
                else -> null
            }
        }.distinct()
    }

    /** Handles of every file on the memory card(s), newest first (cameras number them in order). */
    fun listHandles(): List<Long> =
        session.getStorageIds().filter { (it and 0xFFFFL) != 0L } // low half 0 = no card in that slot
            .flatMap { runCatching { session.getObjectHandles(it) }.getOrDefault(emptyList()) }
            .sortedDescending()

    /** Small thumbnail JPEG (about 160×120) for the photo browser. */
    fun thumbnail(handle: Long): ByteArray = session.getThumb(handle)

    fun objectInfo(handle: Long): ObjectInfo = session.getObjectInfo(handle)

    fun download(handle: Long, info: ObjectInfo = objectInfo(handle)): DownloadedImage =
        DownloadedImage(handle, info, session.getObject(handle))

    /** A JPEG good enough for analysis: Nikon's large preview if available, else the small thumbnail. */
    fun preview(handle: Long): ByteArray =
        if (PtpOp.NIKON_GET_LARGE_THUMB in deviceInfo.operations) runCatching { session.nikonGetLargeThumb(handle) }.getOrElse { session.getThumb(handle) }
        else session.getThumb(handle)
}
