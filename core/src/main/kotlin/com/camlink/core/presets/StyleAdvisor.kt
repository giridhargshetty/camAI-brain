package com.camlink.core.presets

import com.camlink.core.analysis.LightingAnalyzer
import com.camlink.core.analysis.ShotAnalysis

/** What a test shot tells us about the scene, beyond brightness. */
data class SceneFacts(
    val analysis: ShotAnalysis,
    /** Scene brightness at ISO 100, from the test shot's average. */
    val ev100: Double,
    /** Number of faces found. */
    val faceCount: Int,
    /** Linear red ÷ blue of the whole frame: ~1 daylight, <0.85 shade/blue, >1.5 golden hour or tungsten. */
    val warmth: Double?,
    /** Mean brightness (0–1) of the top quarter of the frame (sky). */
    val topLuma: Double?,
)

data class StyleSuggestion(val preset: Preset, val why: String)

data class AutoResult(
    val best: StyleSuggestion,
    val alternatives: List<StyleSuggestion>,
    /** How good the light is and how to make it better, in priority order. */
    val lightAdvice: List<String>,
    /** One line: "EV 13 · hazy sun · 1 face · warm light". */
    val summary: String,
)

/**
 * Picks the style that best fits a test shot, and says how to get better light.
 *
 * Rules of thumb used:
 * - EV100 bands from standard exposure-value tables (bright sun ≈ 15, overcast ≈ 12, bright interior ≈ 8, home lighting ≈ 5–6).
 * - Face size in frame separates headshots from half-length, full-length and environmental framing.
 * - Background ≥ 1 stop brighter than the face = backlight; ≥ 3 stops with a dark face = silhouette.
 * - Warm light: linear R/B above 1.5 outdoors is golden hour; indoors it is tungsten.
 * These are heuristics: the alternatives are there because a single photo can be read more than one way.
 */
object StyleAdvisor {
    private fun p(id: String) = Presets.ALL.first { it.id == id }

    fun suggest(f: SceneFacts): AutoResult {
        val a = f.analysis
        val ev = f.ev100
        val warm = f.warmth ?: 1.0
        val faces = if (a.face == null) 0 else maxOf(1, f.faceCount)
        val faceHeight = a.face?.let { (it.bottom - it.top).toDouble() / a.height } ?: 0.0
        val light = LightingAnalyzer.assess(a, portrait = faces > 0)
        val bgStops = light.backgroundVsSubjectStops
        val outdoorLight = ev >= 10.5
        val candidates = ArrayList<Pair<Double, StyleSuggestion>>()
        fun add(score: Double, id: String, why: String) {
            if (candidates.none { it.second.preset.id == id }) candidates += score to StyleSuggestion(p(id), why)
        }

        if (faces > 0) {
            val faceDark = (a.faceMeanLuma ?: 0.5) < 0.12
            when {
                bgStops != null && bgStops >= 3 && faceDark ->
                    add(10.0, "silhouette", "The person is a dark shape against a much brighter background")
                faces >= 3 -> add(9.0, "group", "$faces faces in the frame")
                faces == 2 -> add(9.0, "couple", "Two faces in the frame")
            }
            when {
                ev < 4 -> {
                    if (a.clippedFraction > 0.01) add(8.0, "party", "Dark scene with bright light sources")
                    add(7.5, "night_portrait", "Very little light: flash on the face, ambient light behind")
                }
                ev < 7 -> {
                    add(7.5, "indoor_model", "Indoor light level")
                    if (a.clippedFraction > 0.01) add(6.0, "party", "Bright light sources in a dim scene")
                    add(5.0, "night_portrait", "If it's too dark for a sharp shot, flash helps")
                }
                ev < 10.5 -> add(7.5, if (warm > 1.4 && ev >= 8) "golden_hour_portrait" else "indoor_model",
                    if (warm > 1.4 && ev >= 8) "Low, warm light" else "Window or bright indoor light")
            }
            if (outdoorLight) {
                if (bgStops != null && bgStops >= 1) add(8.0, "backlit", "Background is ${"%.1f".format(bgStops)} stops brighter than the face: light from behind")
                if (warm > 1.4 && ev < 14) add(8.5, "golden_hour_portrait", "Warm, low sunlight")
                add(6.5, "outdoor_model", "Outdoor daylight")
            }
            when {
                faceHeight > 0.30 -> add(8.8, "headshot", "The face fills a large part of the frame")
                faceHeight in 0.0001..0.07 -> {
                    add(7.8, "full_length", "Small face in the frame: full-length framing")
                    add(7.0, "environmental", "Lots of surroundings around the person")
                }
            }
            if ((a.faceMeanLuma ?: 0.5) > 0.6 && (a.backgroundMeanLuma ?: 0.0) > 0.7) add(6.0, "high_key", "Bright subject on a bright background")
            if ((a.backgroundMeanLuma ?: 1.0) < 0.12 && (a.faceMeanLuma ?: 0.0) > 0.25) add(6.2, "low_key", "Subject lit against a dark background")
        } else {
            val top = f.topLuma ?: a.meanLuma
            when {
                ev < 4 -> add(8.5, "night_city", "Night scene: needs a tripod and long exposure")
                ev < 8 && warm > 1.5 -> add(7.0, "food", "Warm indoor light, close subject (if it's a dish)")
                ev >= 14 && a.meanLuma > 0.65 -> add(8.0, "beach_snow", "Very bright scene overall: sand, snow or water")
            }
            if (warm > 1.4 && ev in 8.0..13.5 && top > a.meanLuma) add(8.6, "sunset", "Warm light and a bright sky")
            if (ev >= 8) {
                add(7.0, "landscape", "Daylight scene without people")
                add(6.0, "architecture", "Daylight scene with structure: buildings or interiors")
                add(5.0, "street", "Daylight scene for candid shooting")
            }
            if (ev in 4.0..10.0) add(5.5, "product", "Indoor light: products and objects")
            add(4.0, "flowers", "Close-up detail")
        }
        if (candidates.isEmpty()) add(1.0, "outdoor_model", "General-purpose")
        val ranked = candidates.sortedByDescending { it.first }.map { it.second }
        return AutoResult(ranked.first(), ranked.drop(1).take(3), lightAdvice(f, faces, light.advice, bgStops), summary(f, faces))
    }

    private fun lightAdvice(f: SceneFacts, faces: Int, lighting: List<String>, bgStops: Double?): List<String> {
        val ev = f.ev100
        val warm = f.warmth ?: 1.0
        val out = ArrayList<String>()
        if (faces > 0) {
            out += when {
                ev >= 14 && (bgStops == null || bgStops < 1) ->
                    "Harsh direct sun: hard shadows under the eyes and nose, and squinting. Best: move into open shade " +
                        "(shade of a building or tree, open sky in front of the face). Or turn the person so the sun is behind them and use Backlit rim light."
                ev >= 12 -> "Good outdoor light (hazy sun or open shade): soft and flattering. Face the person towards the brightest part of the sky."
                ev >= 10.5 -> "Soft overcast light: even and flattering, but can look flat. Turn the person towards the brighter part of the sky for shape."
                ev >= 7 -> "Indoor or window light: place the person 1–2 m from a window, facing it for even light or at 45° for shape. Switch off room lights to avoid mixed colours."
                ev >= 4 -> "Dim room light: risk of blur and noise. Move the person next to a window or a lamp, or use flash (Night portrait style)."
                else -> "Very dark: use the flash (Night portrait) or a tripod with a still subject."
            }
            out += lighting
        } else {
            out += when {
                ev >= 14 -> "Midday sun is flat and harsh for scenery. The first and last hour of sunlight give warmer, side-lit landscapes."
                ev >= 10.5 -> "Even daylight: good for detail and colour."
                ev >= 4 -> "Low light: hold the camera steady or use a tripod; the app keeps ISO as low as the shutter allows."
                else -> "Night: tripod and self-timer (Night city style)."
            }
            if (f.analysis.clippedFraction > 0.05) out += "Part of the frame is blown out (often the sky). Keep the sun out of the frame or use the Sunset style, which protects highlights."
        }
        when {
            warm > 1.5 && ev >= 8 -> out += "Warm golden light right now: the best natural light of the day. Shoot soon, it changes fast."
            warm > 1.5 -> out += "Warm indoor bulb light: skin may look orange. Daylight from a window is cleaner; otherwise shoot RAW+FINE and fix colour later."
            warm < 0.85 -> out += "Cool, bluish light (shade or overcast): the Cloudy or Shade white balance warms skin tones."
        }
        return out
    }

    private fun summary(f: SceneFacts, faces: Int): String {
        val warm = f.warmth
        val tone = when {
            warm == null -> null
            warm > 1.5 -> "warm light"
            warm < 0.85 -> "cool light"
            else -> "neutral light"
        }
        val people = when (faces) { 0 -> "no faces"; 1 -> "1 face"; else -> "$faces faces" }
        return listOfNotNull("EV ${"%.1f".format(f.ev100)}", PresetPlanner.describeLight(f.ev100), people, tone).joinToString(" · ")
    }
}
