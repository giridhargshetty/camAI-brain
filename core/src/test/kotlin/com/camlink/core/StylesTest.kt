package com.camlink.core

import com.camlink.core.analysis.Box
import com.camlink.core.analysis.ShotAnalysis
import com.camlink.core.camera.CameraState
import com.camlink.core.camera.Setting
import com.camlink.core.exposure.Exposure
import com.camlink.core.exposure.Planner
import com.camlink.core.presets.*
import com.camlink.core.ptp.*
import com.camlink.core.rules.RuleEngine
import com.camlink.core.rules.ShotExposure
import kotlin.test.*

class StylesTest {
    private fun st(code: Int, cur: Long, allowed: List<Long>) = Setting(PropDesc(code, PtpType.UINT32, true, cur, cur, PropForm.Enumeration(allowed)), allowed)
    private fun cam() = CameraState(
        "D5600", 1,
        st(PtpProp.F_NUMBER, 560, listOf(560, 630, 710, 800, 900, 1000, 1100, 1300, 1600, 2200)),
        st(PtpProp.EXPOSURE_TIME, Exposure.shutterRaw(1.0 / 60), Exposure.THIRD_STOP_SHUTTERS.map(Exposure::shutterRaw)),
        st(PtpProp.EXPOSURE_INDEX, 400, listOf(100, 200, 400, 800, 1600, 3200)),
        null, battery = 80,
    )

    @Test fun `menu has every category, unique ids, and a plan for every style in any light`() {
        assertEquals(Presets.ALL.size, Presets.ALL.map { it.id }.toSet().size)
        assertTrue(Presets.ALL.size >= 20)
        StyleCategory.entries.filter { it != StyleCategory.MINE }.forEach { c -> assertTrue(Presets.ALL.any { it.category == c }, "no style in $c") }
        for (p in Presets.ALL) for (ev in listOf(-2.0, 4.0, 9.0, 15.0)) {
            val plan = PresetPlanner.plan(p, ev, cam())
            assertTrue(plan.summary.isNotBlank())
            Checklist.build(p, cam(), null, emptySet())
            LensAdvisor.check(p, null)
        }
    }

    @Test fun `silhouette exposes for the bright sky, not the dark person`() {
        val p = Presets.ALL.first { it.id == "silhouette" }
        // Sky at 0.9 (too bright), person at 0.05.
        val a = ShotAnalysis(100, 100, Box(40, 20, 60, 40), 0.05, 0.1, 0.6, 0.0, 0.2,
            subjectMeanLuma = 0.05, backgroundMeanLuma = 0.9, subjectFraction = 0.2, subjectClippedFraction = 0.0, segmented = true)
        val d = RuleEngine.decide(a, ShotExposure(1.0 / 250, 8.0, 100), cam(), p.requirements())
        assertTrue(d.correctionStops < 0, "should darken for the sky: ${d.notes}")
        assertTrue(d.notes.first().startsWith("Measured background"))
        val ev = Planner.meteredEv100(a, 8.0, 1.0 / 250, 100.0, p.faceTargetLuma, p.sceneTargetLuma, p.meterFace, p.meterBackground)
        assertTrue(ev > Exposure.log2(64.0 * 250)) // brighter than the settings assumed
        assertFalse(p.isPortrait)
    }

    @Test fun `night city on a tripod gets a long exposure at low ISO`() {
        val p = Presets.ALL.first { it.id == "night_city" }
        val plan = PresetPlanner.plan(p, ev100 = 3.0, cam())
        assertTrue(plan.summary.endsWith("ISO 100") || plan.summary.endsWith("ISO 200"), plan.summary)
        assertTrue(plan.summary.contains("\""), "expected a multi-second shutter: ${plan.summary}")
    }

    @Test fun `saved reference style keeps its blur reference`() {
        val a = ShotAnalysis(100, 100, null, null, 0.5, 0.5, 0.0, 0.0)
        val p = Presets.fromReference(a, 1.8, 1.0 / 500, refFocal35mm = 75.0, refBlurDiameterMm = 50 / 1.8)
        assertTrue(p.fromReference)
        assertEquals(StyleCategory.MINE, p.category)
        assertTrue(LensAdvisor.check(p, null).any { "of the reference's background blur" in it.message })
    }

    @Test fun portraitMenuHasAFullSection() {
        val portraits = Presets.ALL.filter { it.category == com.camlink.core.presets.StyleCategory.PORTRAITS }
        assertTrue(portraits.size >= 12, "only ${portraits.size} portrait styles")
        // Every portrait style meters the face, except none: they are all about a person.
        assertTrue(portraits.all { it.isPortrait })
    }
}
