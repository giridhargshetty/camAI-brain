package com.camlink.core.presets

import com.camlink.core.camera.CameraState
import com.camlink.core.camera.LensInfo
import kotlin.math.roundToInt

enum class CheckStatus { DONE, TODO, UNKNOWN }

/**
 * Something the app can't do itself and asks you to do on the camera.
 * [needsConfirm] items can't be read back from the camera, so you tick them yourself.
 */
data class CheckItem(
    val id: String,
    val title: String,
    val instruction: String,
    val status: CheckStatus,
    val detail: String? = null,
    val needsConfirm: Boolean = false,
)

/** Facts read from the last photo's EXIF; used when the camera can't report a setting live. */
data class ShotFacts(val focalMm: Double?, val flashFired: Boolean?)

/** Zoom range a style wants, in mm on this camera. */
data class FocalTarget(val minMm: Double, val maxMm: Double, val aimMm: Double) {
    fun contains(mm: Double) = mm >= minMm - 0.5 && mm <= maxMm + 0.5
}

object Checklist {
    /** Kit lens, used when the camera doesn't report its lens. */
    val KIT_LENS = LensInfo(18.0, 55.0, 3.5, 5.6)

    fun focalTarget(intent: FocalIntent, lens: LensInfo): FocalTarget? = when (intent) {
        FocalIntent.Any -> null
        FocalIntent.Tele -> FocalTarget(lens.maxFocalMm * 0.9, lens.maxFocalMm, lens.maxFocalMm)
        FocalIntent.Wide -> FocalTarget(lens.minFocalMm, lens.minFocalMm * 1.34, lens.minFocalMm)
        is FocalIntent.Exactly -> {
            val aim = intent.mm.coerceIn(lens.minFocalMm, lens.maxFocalMm)
            FocalTarget(maxOf(lens.minFocalMm, aim * 0.88), minOf(lens.maxFocalMm, aim * 1.12), aim)
        }
    }

    /** @param focusNote latest focus advice from a photo; shown on the focus item. */
    fun build(p: Preset, cam: CameraState?, last: ShotFacts?, confirmed: Set<String>, focusNote: String? = null): List<CheckItem> {
        val items = ArrayList<CheckItem>()

        items += CheckItem(
            "dial", "Mode dial on M",
            "Turn the mode dial on top of the camera to M, so the app can set aperture, shutter and ISO.",
            when { cam == null -> CheckStatus.UNKNOWN; cam.isManual -> CheckStatus.DONE; else -> CheckStatus.TODO },
            cam?.let { "Now on ${it.modeName}" },
        )

        val lens = cam?.lens ?: KIT_LENS
        focalTarget(p.focal, lens)?.let { t ->
            val now = cam?.focalLengthMm ?: last?.focalMm
            val aim = t.aimMm.roundToInt()
            val where = when (p.focal) {
                FocalIntent.Tele -> " (the longest end)"
                FocalIntent.Wide -> " (the widest end)"
                else -> ""
            }
            items += CheckItem(
                "zoom", "Zoom to ${aim}mm",
                "Turn the zoom ring to ${aim}mm$where, then step forward or back to frame.",
                when { now == null -> if ("zoom" in confirmed) CheckStatus.DONE else CheckStatus.UNKNOWN; t.contains(now) -> CheckStatus.DONE; else -> CheckStatus.TODO },
                now?.let { "Now at ${it.roundToInt()}mm" + if (cam?.focalLengthMm == null) " (from last photo)" else "" },
                needsConfirm = now == null,
            )
        }

        if (p.flash != FlashNeed.ANY) {
            val up = cam?.flashOpen ?: last?.flashFired?.takeIf { it }
            val want = p.flash == FlashNeed.UP
            items += CheckItem(
                "flash", if (want) "Raise the built-in flash" else "Flash down",
                if (want) "Press the flash button (⚡, on the left side of the lens mount) so the flash pops up."
                else "Push the built-in flash down until it clicks shut.",
                when {
                    up == null -> if ("flash" in confirmed) CheckStatus.DONE else CheckStatus.UNKNOWN
                    up == want -> CheckStatus.DONE
                    else -> CheckStatus.TODO
                },
                up?.let { if (it) "Flash is up" else "Flash is down" },
                needsConfirm = up == null,
            )
        }

        if (p.drive != DriveNeed.ANY) {
            val s = cam?.driveMode
            val ok = s != null && s.raw in p.drive.values
            items += CheckItem(
                "drive", "Release mode: ${p.drive.label}",
                "Press the release-mode button (or i → Release mode) and choose ${p.drive.label}. The app sets this itself when the camera allows it.",
                when { ok -> CheckStatus.DONE; s == null -> if ("drive" in confirmed) CheckStatus.DONE else CheckStatus.UNKNOWN; else -> CheckStatus.TODO },
                needsConfirm = s == null,
            )
        }

        p.pictureControl?.let { pc ->
            items += CheckItem(
                "picture_control", "Picture Control: $pc",
                "Press i → Set Picture Control → $pc. This only changes the JPEG look; RAW files are not affected.",
                if ("picture_control" in confirmed) CheckStatus.DONE else CheckStatus.UNKNOWN,
                needsConfirm = true,
            )
        }
        // The viewfinder focus point can't be set over USB: say which mode and where.
        val fp = FocusGuide.planFor(p)
        items += CheckItem(
            "focus", "Focus: ${fp.area.label}",
            "Put the focus point ${fp.where}. ${FocusGuide.howTo(fp)}",
            if ("focus" in confirmed) CheckStatus.DONE else CheckStatus.UNKNOWN,
            focusNote,
            needsConfirm = true,
        )
        return items
    }

    /** Items that still need you; drives the pop-up. */
    fun outstanding(items: List<CheckItem>) = items.filter { it.status != CheckStatus.DONE }

    /** Settings the app should try to set by itself before asking you. */
    fun driveValueToSet(p: Preset, cam: CameraState): Long? {
        val s = cam.driveMode ?: return null
        if (p.drive == DriveNeed.ANY || !s.writable || s.raw in p.drive.values) return null
        return p.drive.values.firstOrNull { it in s.allowed }
    }
}
