package com.camlink.core

import com.camlink.core.analysis.Box
import com.camlink.core.analysis.ShotAnalysis
import com.camlink.core.exposure.Exposure
import com.camlink.core.exposure.Planner
import com.camlink.core.presets.FLASH_SYNC_SEC
import com.camlink.core.presets.Presets
import com.camlink.core.presets.SceneFacts
import com.camlink.core.presets.SkinTone
import com.camlink.core.presets.StyleAdvisor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AdvisorTest {
    private fun shot(face: Box? = null, faceL: Double? = null, bg: Double? = null, mean: Double = 0.45, clipped: Double = 0.0) =
        ShotAnalysis(
            1000, 1000, face, faceL, mean, mean, clipped, 0.0,
            faceLeftLuma = faceL, faceRightLuma = faceL, subjectMeanLuma = faceL, backgroundMeanLuma = bg,
            subjectFraction = if (face != null) 0.2 else 0.0, subjectClippedFraction = 0.0, segmented = face != null,
        )

    private val midFace = Box(450, 300, 550, 450) // 15% of the frame height

    @Test fun harshSunPortraitSuggestsOutdoorAndShade() {
        val r = StyleAdvisor.suggest(SceneFacts(shot(midFace, 0.55, 0.5), 15.0, 1, 1.0, 0.6))
        assertEquals("outdoor_model", r.best.preset.id)
        assertTrue(r.lightAdvice.first().contains("open shade"))
    }

    @Test fun brightBackgroundBehindFaceIsBacklit() {
        val r = StyleAdvisor.suggest(SceneFacts(shot(midFace, 0.35, 0.85), 13.0, 1, 1.0, 0.9))
        assertEquals("backlit", r.best.preset.id)
    }

    @Test fun threeFacesIsGroup() {
        val r = StyleAdvisor.suggest(SceneFacts(shot(midFace, 0.55, 0.5), 12.0, 3, 1.0, 0.6))
        assertEquals("group", r.best.preset.id)
    }

    @Test fun bigFaceIsHeadshot() {
        val r = StyleAdvisor.suggest(SceneFacts(shot(Box(300, 200, 700, 700), 0.55, 0.5), 12.5, 1, 1.0, 0.6))
        assertEquals("headshot", r.best.preset.id)
    }

    @Test fun darkSceneWithoutPeopleIsNightCity() {
        val r = StyleAdvisor.suggest(SceneFacts(shot(mean = 0.2), 2.0, 0, 1.2, 0.1))
        assertEquals("night_city", r.best.preset.id)
    }

    @Test fun warmBrightSkyIsSunset() {
        val r = StyleAdvisor.suggest(SceneFacts(shot(mean = 0.4), 11.0, 0, 1.8, 0.7))
        assertEquals("sunset", r.best.preset.id)
        assertTrue(r.alternatives.isNotEmpty())
    }

    @Test fun deepSkinToneExposesFaceDarker() {
        val p = Presets.ALL.first { it.id == "outdoor_model" }
        val deep = p.withSkinTone(SkinTone.DEEP).faceTargetLuma
        val light = p.withSkinTone(SkinTone.LIGHT).faceTargetLuma
        assertTrue(deep < p.faceTargetLuma && p.faceTargetLuma < light)
        val stops = Exposure.log2(Exposure.srgbToLinear(p.faceTargetLuma) / Exposure.srgbToLinear(deep))
        assertEquals(0.67, stops, 0.01)
    }

    @Test fun flashStylesNeverExceedSyncSpeed() {
        val shutters = Exposure.THIRD_STOP_SHUTTERS.map(Exposure::shutterRaw)
        // Bright light would normally pick a very fast shutter.
        val a = Planner.allocate(Planner.gainFor(14.0, 5.6), shutters, listOf(100L, 200L, 400L), 1.0 / 30, 3200, FLASH_SYNC_SEC)!!
        assertTrue(Exposure.shutterSeconds(a.shutterRaw)!! >= FLASH_SYNC_SEC * 0.99)
        assertEquals(FLASH_SYNC_SEC, Presets.ALL.first { it.id == "night_portrait" }.fastestShutterSec)
    }
}

class FocusTest {
    private fun p(id: String) = Presets.ALL.first { it.id == id }

    /** Textured (sharp) block where [sharp] is, flat elsewhere; a softer-textured face box. */
    private fun image(w: Int, h: Int, sharp: Box, face: Box, faceContrast: Int): ByteArray {
        val l = ByteArray(w * h) { 128.toByte() }
        for (y in 0 until h) for (x in 0 until w) {
            val inSharp = x in sharp.left until sharp.right && y in sharp.top until sharp.bottom
            val inFace = x in face.left until face.right && y in face.top until face.bottom
            val amp = when { inFace -> faceContrast; inSharp -> 80; else -> 0 }
            if (amp > 0) l[y * w + x] = (128 + if ((x + y) % 2 == 0) amp else -amp).toByte()
        }
        return l
    }

    @Test fun softFaceWithSharpBackgroundIsReportedAsMissedFocus() {
        val face = Box(40, 30, 80, 80)
        val luma = image(180, 180, Box(130, 130, 180, 180), face, faceContrast = 10)
        val m = com.camlink.core.analysis.Sharpness.measure(luma, 180, 180, face)
        val a = ShotAnalysis(180, 180, face, 0.5, 0.5, 0.5, 0.0, 0.0)
        val adv = com.camlink.core.presets.FocusGuide.afterShot(p("outdoor_model"), a, m, null)!!
        assertTrue(adv.missed)
        assertTrue("lower right" in adv.text, adv.text)
    }

    @Test fun sharpFaceNeedsNoChange() {
        val face = Box(40, 30, 80, 80)
        val luma = image(180, 180, Box(130, 130, 180, 180), face, faceContrast = 80)
        val m = com.camlink.core.analysis.Sharpness.measure(luma, 180, 180, face)
        val a = ShotAnalysis(180, 180, face, 0.5, 0.5, 0.5, 0.0, 0.0)
        assertEquals(null, com.camlink.core.presets.FocusGuide.afterShot(p("outdoor_model"), a, m, "top"))
    }

    @Test fun subjectMovingToAnotherPartOfTheFrameAsksToMoveThePoint() {
        val a = ShotAnalysis(300, 300, Box(220, 120, 280, 180), 0.5, 0.5, 0.5, 0.0, 0.0)
        val adv = com.camlink.core.presets.FocusGuide.afterShot(p("headshot"), a, null, "centre")!!
        assertTrue(!adv.missed && adv.zone == "right")
        assertTrue("outside the focus points" in adv.text)
    }

    @Test fun everyStyleHasAFocusPlanInTheChecklist() {
        for (s in Presets.ALL) {
            val items = com.camlink.core.presets.Checklist.build(s, null, null, emptySet())
            assertTrue(items.any { it.id == "focus" && it.needsConfirm }, s.id)
        }
        assertEquals(com.camlink.core.presets.AfArea.TRACKING_3D, com.camlink.core.presets.FocusGuide.planFor(p("sports")).area)
        assertEquals(com.camlink.core.presets.AfArea.MANUAL, com.camlink.core.presets.FocusGuide.planFor(p("night_city")).area)
    }
}

class TestShotMeterTest {
    private val shutters = Exposure.THIRD_STOP_SHUTTERS.map(Exposure::shutterRaw)
    private val isos = listOf(100L, 200L, 400L, 800L, 1600L, 3200L, 6400L)

    private fun cam(shutterSec: Double, iso: Long): com.camlink.core.camera.CameraState {
        fun setting(code: Int, cur: Long, allowed: List<Long>) = com.camlink.core.camera.Setting(
            com.camlink.core.ptp.PropDesc(code, com.camlink.core.ptp.PtpType.UINT32, true, cur, cur, com.camlink.core.ptp.PropForm.Enumeration(allowed)), allowed,
        )
        return com.camlink.core.camera.CameraState(
            "D5600", 1L, null,
            setting(com.camlink.core.ptp.PtpProp.EXPOSURE_TIME, Exposure.shutterRaw(shutterSec), shutters),
            setting(com.camlink.core.ptp.PtpProp.EXPOSURE_INDEX, iso, isos), null, battery = 3,
        )
    }

    @Test fun underexposedMeterGivesMoreLight() {
        // Meter at −2 (Nikon: under), so two stops more light: 1/500 → 1/125 at ISO 100.
        val stops = com.camlink.core.presets.TestShotMeter.stopsNeeded(-2.0, 1.0)
        assertEquals(2.0, stops, 1e-9)
        val a = com.camlink.core.presets.TestShotMeter.settingsFor(cam(1.0 / 500, 100), stops)!!
        assertEquals(1.0 / 125, Exposure.shutterSeconds(a.shutterRaw)!!, 0.0005)
    }

    @Test fun darkSceneRaisesIsoInsteadOfGoingBelowHandheldShutter() {
        val a = com.camlink.core.presets.TestShotMeter.settingsFor(cam(1.0 / 60, 100), 4.0)!!
        assertTrue(Exposure.shutterSeconds(a.shutterRaw)!! <= 1.0 / 30 + 1e-6)
        assertTrue(a.iso >= 800)
    }

    @Test fun detectsAnInvertedMeter() {
        assertTrue(com.camlink.core.presets.TestShotMeter.signLooksInverted(-1.5, -2.9))
        assertTrue(!com.camlink.core.presets.TestShotMeter.signLooksInverted(-1.5, -0.2))
    }
}
