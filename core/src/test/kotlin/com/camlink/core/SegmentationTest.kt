package com.camlink.core

import com.camlink.core.analysis.*
import com.camlink.core.camera.CameraState
import com.camlink.core.camera.Setting
import com.camlink.core.exposure.Exposure
import com.camlink.core.ptp.*
import com.camlink.core.rules.Requirements
import com.camlink.core.rules.RuleEngine
import com.camlink.core.rules.ShotExposure
import kotlin.test.*

/** Synthetic backlit portrait: bright sky, person in the middle, face lit from the left. */
private class Scene(val w: Int = 100, val h: Int = 100) {
    val luma = ByteArray(w * h)
    val labels = ByteArray(w * h)
    val face = Box(40, 20, 60, 40)
    fun paint(box: Box, label: Int, value: Int) {
        for (y in box.top until box.bottom) for (x in box.left until box.right) {
            luma[y * w + x] = value.toByte(); labels[y * w + x] = label.toByte()
        }
    }
    init {
        paint(Box(0, 0, w, h), SegLabel.BACKGROUND, 252)          // blown sky
        paint(Box(35, 15, 65, 100), SegLabel.CLOTHES, 60)         // body
        paint(Box(40, 15, 60, 20), SegLabel.HAIR, 40)             // hair inside face box
        paint(Box(40, 20, 50, 40), SegLabel.FACE_SKIN, 110)       // image-left half of face
        paint(Box(50, 20, 60, 40), SegLabel.FACE_SKIN, 60)        // image-right half, in shadow
    }
}

class SegmentationTest {
    @Test fun `face brightness uses skin only and splits left and right`() {
        val s = Scene()
        val a = LumaAnalyzer.analyze(s.luma, s.w, s.h, Box(40, 15, 60, 40), s.labels, faceSplitX = 50)
        assertEquals((110 + 60) / 2.0 / 255, a.faceMeanLuma!!, 1e-9) // hair (40) excluded
        assertEquals(110 / 255.0, a.faceLeftLuma!!, 1e-9)
        assertEquals(60 / 255.0, a.faceRightLuma!!, 1e-9)
        assertEquals(252 / 255.0, a.backgroundMeanLuma!!, 1e-9)
        assertEquals(0.0, a.subjectClippedFraction!!, 1e-9)
        assertTrue(a.clippedFraction > 0.5)
    }

    @Test fun `without segmentation it falls back to the face box`() {
        val s = Scene()
        val a = LumaAnalyzer.analyze(s.luma, s.w, s.h, s.face)
        assertFalse(a.segmented)
        assertNull(a.backgroundMeanLuma)
        assertNull(a.faceLeftLuma)
        assertEquals((110 + 60) / 2.0 / 255, a.faceMeanLuma!!, 1e-9)
    }

    @Test fun `lighting report finds backlight and side light`() {
        val s = Scene()
        val a = LumaAnalyzer.analyze(s.luma, s.w, s.h, s.face, s.labels, 50)
        val r = LightingAnalyzer.assess(a, portrait = true)
        assertTrue(r.backlit)
        assertEquals(LightSide.LEFT, r.brighterSide)
        assertTrue(r.sideStops!! > 1.0)
        assertTrue(r.advice.any { it.startsWith("Backlit") })
        assertTrue(r.advice.any { it.startsWith("Strong side light from the left") })
        assertTrue(LightingAnalyzer.assess(a, portrait = false).advice.isEmpty())
    }

    private fun manualCam(): CameraState {
        fun st(code: Int, cur: Long, allowed: List<Long>) = Setting(PropDesc(code, PtpType.UINT32, true, cur, cur, PropForm.Enumeration(allowed)), allowed)
        return CameraState(
            "D5600", 1, st(PtpProp.F_NUMBER, 560, listOf(560)),
            st(PtpProp.EXPOSURE_TIME, Exposure.shutterRaw(1.0 / 500), Exposure.THIRD_STOP_SHUTTERS.map(Exposure::shutterRaw)),
            st(PtpProp.EXPOSURE_INDEX, 100, listOf(100, 200, 400, 800, 1600)),
            null, battery = 50,
        )
    }

    @Test fun `backlit portrait still brightens the face despite blown sky`() {
        val s = Scene()
        val a = LumaAnalyzer.analyze(s.luma, s.w, s.h, s.face, s.labels, 50)
        val d = RuleEngine.decide(a, ShotExposure(1.0 / 500, 5.6, 100), manualCam(), Requirements())
        assertTrue(d.correctionStops > 0, d.notes.toString())
        assertTrue(d.notes.any { it.startsWith("Background is blown out") })
        // Without segmentation the old rule refuses to brighten.
        val plain = LumaAnalyzer.analyze(s.luma, s.w, s.h, s.face)
        assertEquals(0.0, RuleEngine.decide(plain, ShotExposure(1.0 / 500, 5.6, 100), manualCam(), Requirements()).correctionStops)
    }
}
