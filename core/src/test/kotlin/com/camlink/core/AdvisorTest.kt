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
