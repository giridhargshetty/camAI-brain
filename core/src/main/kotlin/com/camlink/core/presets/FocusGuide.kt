package com.camlink.core.presets

import com.camlink.core.analysis.Box
import com.camlink.core.analysis.FocusMeasure
import com.camlink.core.analysis.ShotAnalysis

/** D5600 viewfinder AF-area modes (i → AF-area mode). */
enum class AfArea(val label: String) {
    SINGLE("Single-point AF"),
    DYNAMIC("Dynamic-area AF (21 points)"),
    TRACKING_3D("3D-tracking"),
    AUTO("Auto-area AF"),
    MANUAL("Manual focus (Live View, zoomed in)"),
}

/** How to focus for a style: AF-area mode and where to put the point. */
data class FocusPlan(val area: AfArea, val where: String)

/** Advice from one photo, when something about focus should change. */
data class FocusAdvice(
    val text: String,
    /** Where the subject was in the frame (3×3 grid), e.g. "upper left". */
    val zone: String?,
    /** The face doesn't look like the sharpest part of the photo. */
    val missed: Boolean,
)

/**
 * Focus guidance. The app can't move the D5600's viewfinder focus point over USB, so it says which
 * AF-area mode to use, where to put the point, and when a photo suggests the point needs moving.
 */
object FocusGuide {
    /** Below this, the face is much softer than another part of the photo: focus probably missed. */
    const val MISSED_RATIO = 0.45

    fun planFor(p: Preset): FocusPlan = when {
        p.id == "night_city" -> FocusPlan(AfArea.MANUAL, "AF struggles in the dark: in Live View zoom in on a bright light and turn the focus ring until it is a sharp point")
        p.meterBackground -> FocusPlan(AfArea.SINGLE, "on the edge of the person's outline (high contrast), not on the empty sky")
        p.id == "group" -> FocusPlan(AfArea.SINGLE, "on a face in the front row, about a third of the way into the group")
        p.id == "couple" -> FocusPlan(AfArea.SINGLE, "on the eye of the person nearer the camera")
        p.id == "stage" -> FocusPlan(AfArea.DYNAMIC, "on the performer; dynamic-area keeps focus if they move off the point")
        p.focusMode == FocusMode.AF_C -> FocusPlan(AfArea.TRACKING_3D, "start the point on the subject's face, half-press and keep holding: the camera follows them")
        p.id == "street" -> FocusPlan(AfArea.AUTO, "auto-area finds the nearest subject so you can shoot fast")
        p.id in setOf("food", "flowers", "product") -> FocusPlan(AfArea.SINGLE, "on the most important detail: the front of the dish, the centre of the flower, the product's label or logo")
        p.category == StyleCategory.PLACES || p.id == "sunset" -> FocusPlan(AfArea.SINGLE, "about a third of the way into the scene, not on the sky, so near and far are both sharp at f/8")
        p.meterFace -> FocusPlan(AfArea.SINGLE, "on the eye nearer to the camera")
        else -> FocusPlan(AfArea.AUTO, "on the main subject")
    }

    /** How to set it on the D5600. */
    fun howTo(plan: FocusPlan): String = when (plan.area) {
        AfArea.MANUAL -> "The AF-P kit lens has no AF/MF switch: press i → Focus mode → MF, start Live View, zoom in with the + button and turn the focus ring."
        else -> "Press i → AF-area mode → ${plan.area.label}. Move the point with the arrow pad (multi selector)."
    }

    /**
     * Checks a photo for things that call for a different focus point. Returns null when nothing
     * needs changing. [lastZone] is where the subject was in the previous photo.
     */
    fun afterShot(p: Preset, a: ShotAnalysis, m: FocusMeasure?, lastZone: String?): FocusAdvice? {
        val face = a.face ?: return null
        val zone = zoneOf(face, a.width, a.height)
        val plan = planFor(p)
        val ratio = m?.faceRatio
        // Only meaningful with a shallow focus zone; at f/8 the whole frame is meant to be sharp.
        val shallow = p.aperture == ApertureChoice.WIDEST
        if (shallow && ratio != null && ratio < MISSED_RATIO) {
            val there = zoneOf(m.sharpestTile, a.width, a.height)
            return FocusAdvice(
                "Focus may have missed the face: the $there of the photo is sharper than the face. Put the focus point " +
                    "on the nearer eye (in the $zone of the frame, ${plan.area.label}) and half-press until the focus dot lights before shooting.",
                zone, missed = true,
            )
        }
        if (lastZone != null && zone != lastZone) {
            val edge = outsideAfPoints(face, a.width, a.height)
            return FocusAdvice(
                "Your subject moved to the $zone of the frame. Move the focus point there with the arrow pad." +
                    if (edge) " That's outside the focus points: focus with the nearest point, or use the centre point, half-press, and recompose." else "",
                zone, missed = false,
            )
        }
        return null
    }

    fun zoneOf(b: Box, w: Int, h: Int): String {
        val cx = (b.left + b.right) / 2.0 / w
        val cy = (b.top + b.bottom) / 2.0 / h
        val col = when { cx < 1.0 / 3 -> 0; cx < 2.0 / 3 -> 1; else -> 2 }
        val row = when { cy < 1.0 / 3 -> 0; cy < 2.0 / 3 -> 1; else -> 2 }
        return listOf(
            listOf("upper left", "top", "upper right"),
            listOf("left", "centre", "right"),
            listOf("lower left", "bottom", "lower right"),
        )[row][col]
    }

    /** The D5600's 39 points cover roughly the middle of the frame (approximate). */
    fun outsideAfPoints(b: Box, w: Int, h: Int): Boolean {
        val cx = (b.left + b.right) / 2.0 / w
        val cy = (b.top + b.bottom) / 2.0 / h
        return cx < 0.22 || cx > 0.78 || cy < 0.28 || cy > 0.72
    }
}
