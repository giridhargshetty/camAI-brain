package com.camlink.core

import com.camlink.core.analysis.Box
import com.camlink.core.analysis.ShotAnalysis
import com.camlink.core.camera.CameraState
import com.camlink.core.camera.Setting
import com.camlink.core.exposure.Exposure
import com.camlink.core.exposure.Planner
import com.camlink.core.presets.PresetPlanner
import com.camlink.core.presets.Presets
import com.camlink.core.presets.Checklist
import com.camlink.core.presets.CheckStatus
import com.camlink.core.presets.ShotFacts
import com.camlink.core.presets.LensAdvisor
import com.camlink.core.presets.Severity
import com.camlink.core.ptp.*
import kotlin.test.*

class PresetTest {
    private fun setting(code: Int, cur: Long, allowed: List<Long>) =
        Setting(PropDesc(code, PtpType.UINT32, true, cur, cur, PropForm.Enumeration(allowed)), allowed)

    private val isos = listOf(100L, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 6400)
    // Allowed apertures at 55mm on the kit lens.
    private fun cam(mode: Long = 1) = CameraState(
        "D5600", mode,
        setting(PtpProp.F_NUMBER, 560, listOf(560, 630, 710, 800, 900, 1000, 1100, 1300, 1400, 1600, 1800, 2000, 2200)),
        setting(PtpProp.EXPOSURE_TIME, Exposure.shutterRaw(1.0 / 60), Exposure.THIRD_STOP_SHUTTERS.map(Exposure::shutterRaw)),
        setting(PtpProp.EXPOSURE_INDEX, 400, isos),
        setting(PtpProp.EXPOSURE_BIAS, 0, listOf(-1000, -667, -333, 0, 333, 667, 1000)),
        setting(PtpProp.WHITE_BALANCE, 2, listOf(2, 4, 6, 0x8010, 0x8011)),
        setting(PtpProp.FOCUS_MODE, 0x8012, listOf(0x8010, 0x8011, 0x8012)),
        battery = 3,
    )

    @Test fun `metered EV is the settings EV when the shot is already on target`() {
        // f/5.6 1/125 ISO 100 is EV ≈ 11.9.
        val ev = Planner.meteredEv100(5.6, 1.0 / 125, 100.0, measuredLuma = 0.55, targetLuma = 0.55)
        assertEquals(Exposure.log2(5.6 * 5.6 * 125), ev, 1e-9)
        // A shot that came out 1 stop too dark means the scene is 1 EV darker than the settings assumed.
        val dark = Planner.meteredEv100(5.6, 1.0 / 125, 100.0, measuredLuma = 0.55, targetLuma = 0.55) -
            Planner.meteredEv100(5.6, 1.0 / 125, 100.0, measuredLuma = 0.3982, targetLuma = 0.55)
        assertEquals(1.0, dark, 0.02)
    }

    @Test fun `outdoor model in open shade gets widest aperture, fast shutter, low ISO`() {
        val p = PresetPlanner.plan(Presets.ALL.first { it.id == "outdoor_model" }, ev100 = 12.0, cam = cam())
        assertTrue(p.summary.startsWith("f/5.6"))
        // EV12 at f/5.6: 1/125 @ ISO100. Minimum 1/250 → 1/250 @ ISO 200.
        assertEquals("f/5.6  1/250  ISO 200", p.summary)
        assertTrue(p.changes.any { it.label == "Focus → AF-S" })
    }

    @Test fun `kids indoors hits the ISO ceiling and says so`() {
        val p = PresetPlanner.plan(Presets.ALL.first { it.id == "kids" }, ev100 = 6.0, cam = cam())
        assertTrue(p.summary.endsWith("ISO 6400"), p.summary)
        assertTrue(p.notes.any { it.startsWith("Not enough light") })
        assertTrue(p.changes.any { it.label == "Focus → AF-C" })
    }

    @Test fun `sunset uses f8 and daylight white balance`() {
        val p = PresetPlanner.plan(Presets.ALL.first { it.id == "sunset" }, ev100 = 10.0, cam = cam())
        assertTrue(p.summary.startsWith("f/8"))
        assertTrue(p.changes.any { it.label == "White balance → Daylight" })
    }

    @Test fun `aperture priority mode only sets aperture`() {
        val p = PresetPlanner.plan(Presets.ALL.first { it.id == "landscape" }, ev100 = 14.0, cam = cam(mode = 3))
        assertTrue(p.changes.none { it.setting.code == PtpProp.EXPOSURE_TIME || it.setting.code == PtpProp.EXPOSURE_INDEX })
        assertTrue(p.notes.any { "Turn the dial to M" in it })
    }

    @Test fun `reference photo keeps its brightness and warns about unreachable aperture`() {
        val a = ShotAnalysis(100, 100, Box(1, 1, 5, 5), 0.62, 0.5, 0.5, 0.002, 0.0)
        val p = Presets.fromReference(a, refF = 1.8, refShutterSec = 1.0 / 500)
        assertEquals(0.62, p.requirements().faceTargetLuma)
        assertEquals(1.0 / 500, p.minShutterSec)
        assertEquals(560L, Presets.chooseAperture(p, listOf(560, 630, 800)))
    }

    // ---- Checklist + lens ----

    private fun withLens(c: CameraState, focal: Double?, flash: Boolean?, drive: Long? = null) = c.copy(
        focalLengthMm = focal, flashOpen = flash,
        lens = com.camlink.core.camera.LensInfo(18.0, 55.0, 3.5, 5.6),
        driveMode = drive?.let { setting(PtpProp.STILL_CAPTURE_MODE, it, listOf(1, 2, 0x8010, 0x8011)) },
    )

    @Test fun `checklist asks to zoom and lower the flash, then ticks them off`() {
        val p = Presets.ALL.first { it.id == "outdoor_model" }
        val before = Checklist.build(p, withLens(cam(), focal = 24.0, flash = true), null, emptySet())
        assertEquals(CheckStatus.DONE, before.first { it.id == "dial" }.status)
        assertEquals(CheckStatus.TODO, before.first { it.id == "zoom" }.status)
        assertEquals("Zoom to 55mm", before.first { it.id == "zoom" }.title)
        assertEquals(CheckStatus.TODO, before.first { it.id == "flash" }.status)
        assertTrue(before.first { it.id == "picture_control" }.needsConfirm)

        val after = Checklist.build(p, withLens(cam(), focal = 55.0, flash = false, drive = 1), null, setOf("picture_control", "focus"))
        assertTrue(Checklist.outstanding(after).isEmpty(), "outstanding: ${Checklist.outstanding(after)}")
    }

    @Test fun `zoom falls back to the last photo's EXIF and to manual confirm`() {
        val p = Presets.ALL.first { it.id == "landscape" }
        val fromExif = Checklist.build(p, withLens(cam(), focal = null, flash = null), ShotFacts(18.0, false), emptySet())
        assertEquals(CheckStatus.DONE, fromExif.first { it.id == "zoom" }.status)
        val unknown = Checklist.build(p, withLens(cam(), focal = null, flash = null), null, emptySet())
        assertEquals(CheckStatus.UNKNOWN, unknown.first { it.id == "zoom" }.status)
        assertTrue(unknown.first { it.id == "zoom" }.needsConfirm)
    }

    @Test fun `kids style sets burst mode itself`() {
        val p = Presets.ALL.first { it.id == "kids" }
        val plan = PresetPlanner.plan(p, 13.0, withLens(cam(), 35.0, false, drive = 1))
        assertTrue(plan.changes.any { it.label == "Release mode → Continuous (burst)" && it.newRaw == 2L })
    }

    @Test fun `lens advisor flags a fast reference lens and a long reference focal length`() {
        val a = ShotAnalysis(100, 100, Box(1, 1, 5, 5), 0.6, 0.5, 0.5, 0.0, 0.0)
        // 85mm f/1.8 on full frame: 47mm aperture. On DX that framing needs ~57mm.
        val ref = Presets.fromReference(a, refF = 1.8, refShutterSec = 1.0 / 250, refFocal35mm = 135.0)
        val adv = LensAdvisor.check(ref, com.camlink.core.camera.LensInfo(18.0, 55.0, 3.5, 5.6), refBlurDiameterMm = 135 / 1.8)
        assertTrue(adv.any { it.title == "Lens can't zoom in far enough" && "90mm" in it.message })
        val ap = adv.single { it.title == "Lens is slower than this look wants" }
        assertEquals(Severity.WARN, ap.severity)
        assertTrue("13% of the reference" in ap.message, ap.message) // 55/5.6 = 9.8mm vs 75mm
    }

    @Test fun `built-in style with kit lens gets advice, not a hard warning, for small gaps`() {
        val kids = Presets.ALL.first { it.id == "kids" } // ideal f/2.8 vs f/5.6 at 55mm = 2 stops
        assertEquals(Severity.WARN, LensAdvisor.check(kids, null).single().severity)
        val fast = com.camlink.core.camera.LensInfo(35.0, 35.0, 1.8, 1.8)
        assertTrue(LensAdvisor.check(kids, fast).isEmpty())
    }

    @Test fun `camera meter gives scene EV without a photo`() {
        val c = cam().copy(meterEv = 1.0) // settings f/5.6 1/60 ISO 400 would overexpose by 1 EV
        val settingsEv = Exposure.log2(5.6 * 5.6 * 60) - 2.0
        assertEquals(settingsEv + 1.0, PresetPlanner.meterEv100(c)!!, 0.01)
        assertNull(PresetPlanner.meterEv100(c.copy(meterEv = 3.0))) // pinned
        assertNull(PresetPlanner.meterEv100(cam(mode = 3).copy(meterEv = 0.0)))
    }
}
