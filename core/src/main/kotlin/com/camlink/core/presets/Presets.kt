package com.camlink.core.presets

import com.camlink.core.analysis.ShotAnalysis
import com.camlink.core.exposure.Exposure
import com.camlink.core.ptp.DriveMode
import com.camlink.core.rules.Requirements
import kotlin.math.abs

enum class ApertureChoice { WIDEST, MIDDLE_F8 }

/** PTP white balance values, standard and Nikon (checked against libgphoto2). Applied only if the camera offers them. */
enum class WhiteBalance(val raw: Long, val label: String) {
    AUTO(0x0002, "Auto"),
    DAYLIGHT(0x0004, "Daylight"),
    CLOUDY(0x8010, "Cloudy"),
    SHADE(0x8011, "Shade"),
    INCANDESCENT(0x0006, "Incandescent"),
}

/** Nikon PTP focus-mode values (checked against libgphoto2). Applied only if the camera offers them. */
enum class FocusMode(val raw: Long, val label: String) {
    AF_S(0x8010, "AF-S"),
    AF_C(0x8011, "AF-C"),
}

/** Where on the zoom range the style wants to be. Resolved against the attached lens. */
sealed interface FocalIntent {
    data object Any : FocalIntent
    /** Longest end: portraits, bokeh. */
    data object Tele : FocalIntent
    /** Widest end: landscapes. */
    data object Wide : FocalIntent
    /** A specific focal length on this camera (reference photos), in mm. */
    data class Exactly(val mm: Double) : FocalIntent
}

enum class FlashNeed { ANY, UP, DOWN }
enum class DriveNeed(val label: String, val values: List<Long>) {
    ANY("", emptyList()),
    SINGLE("Single frame", listOf(DriveMode.SINGLE)),
    CONTINUOUS("Continuous (burst)", listOf(DriveMode.BURST, DriveMode.NIKON_CONTINUOUS_LOW)),
    /** Self-timer: no camera shake from pressing the button (tripod shots). */
    TIMER("Self-timer", listOf(DriveMode.NIKON_TIMER)),
}

/**
 * Skin reflects different amounts of light. Each style's face brightness is set for medium skin;
 * this shifts it so light skin isn't dull and deep skin isn't washed out (Zone System: light skin
 * sits about one stop over middle grey, deep skin around or below it).
 */
enum class SkinTone(val label: String, val stops: Double) {
    LIGHT("Light", +0.33),
    MEDIUM("Medium", 0.0),
    DEEP("Deep", -0.67),
}

/** D5600 built-in flash sync speed: faster shutter speeds would cut off the flash. */
const val FLASH_SYNC_SEC = 1.0 / 200

/** Menu sections. */
enum class StyleCategory(val label: String) {
    PORTRAITS("Portraits"),
    PEOPLE("People & groups"),
    PLACES("Landscape & travel"),
    ACTION("Action & movement"),
    NIGHT("Night & low light"),
    CLOSE_UP("Close-up, food & products"),
    MINE("My styles"),
}

/** A look to aim for: the creative intent, expressed as constraints the planner can satisfy in any light. */
data class Preset(
    val id: String,
    val title: String,
    val subtitle: String,
    val aperture: ApertureChoice,
    /** Fixed aperture from a reference photo (overrides [aperture] when set and possible). */
    val fixedF: Double? = null,
    val minShutterSec: Double,
    val maxIso: Long,
    /** Expose for the face, or for the scene. */
    val meterFace: Boolean,
    val faceTargetLuma: Double = 0.55,
    val sceneTargetLuma: Double = 0.46,
    /** Stricter highlight protection for skies and lights. */
    val maxClippedFraction: Double = 0.01,
    val whiteBalance: WhiteBalance = WhiteBalance.AUTO,
    val focusMode: FocusMode = FocusMode.AF_S,
    val focal: FocalIntent = FocalIntent.Any,
    val flash: FlashNeed = FlashNeed.ANY,
    val drive: DriveNeed = DriveNeed.ANY,
    /** Picture Control to choose on the camera (affects JPEGs only). Null = don't care. */
    val pictureControl: String? = null,
    /** Aperture a pro would use for this look; used to warn when the lens can't get there. */
    val idealF: Double? = null,
    /** Advice that can't be checked by the app (light, posing, composition). */
    val tips: List<String>,
    /** Two colours for the illustrated card (ARGB). */
    val colors: Pair<Long, Long>,
    val emoji: String,
    val category: StyleCategory = StyleCategory.PEOPLE,
    /** Expose for the background (silhouettes) instead of the face or centre. */
    val meterBackground: Boolean = false,
    /** Built from one of your photos (stronger lens warnings: you expect to match it). */
    val fromReference: Boolean = false,
    /** Reference photo's physical aperture diameter (focal ÷ f-number), to compare background blur. */
    val refBlurDiameterMm: Double? = null,
) {
    /** Fastest shutter this style may use: flash styles are held to the flash sync speed. */
    val fastestShutterSec: Double? get() = if (flash == FlashNeed.UP) FLASH_SYNC_SEC else null

    /** The same look, with the face brightness adjusted for [tone]. */
    fun withSkinTone(tone: SkinTone): Preset {
        if (tone.stops == 0.0 || !meterFace) return this
        val lin = Exposure.srgbToLinear(faceTargetLuma) * Math.pow(2.0, tone.stops)
        return copy(faceTargetLuma = Exposure.linearToSrgb(lin).coerceIn(0.25, 0.80))
    }

    /** Styles about a person: lighting advice is given for these. */
    val isPortrait: Boolean get() = (meterFace || flash == FlashNeed.UP) && !meterBackground

    fun requirements(autoApply: Boolean = true) = Requirements(
        faceTargetLuma = if (meterFace) faceTargetLuma else sceneTargetLuma,
        sceneTargetLuma = sceneTargetLuma,
        minShutterSec = minShutterSec,
        maxIso = maxIso,
        fastestShutterSec = fastestShutterSec,
        maxClippedFraction = maxClippedFraction,
        ignoreBackgroundClipping = meterFace && !meterBackground,
        meterBackground = meterBackground,
        autoApply = autoApply,
    )
}

/** Presets tuned for a D5600 with the AF-P 18–55mm f/3.5–5.6 kit lens; they adapt to other lenses. */
object Presets {
    /** APS-C (Nikon DX) crop factor, for converting 35mm-equivalent focal lengths. */
    const val DX_CROP = 1.5

    val ALL: List<Preset> = listOf(
        Preset(
            "outdoor_model", "Outdoor model", "Soft background, glowing skin",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 250, maxIso = 1600, meterFace = true, faceTargetLuma = 0.58,
            focal = FocalIntent.Tele, flash = FlashNeed.DOWN, drive = DriveNeed.SINGLE, pictureControl = "Portrait", idealF = 2.0,
            tips = listOf("Model in open shade, or with the sun behind them", "Background 5–10 m behind the model; step back and zoom in to frame"),
            colors = 0xFFF2B880 to 0xFF6B8F71, emoji = "🧍", category = StyleCategory.PORTRAITS,
        ),
        Preset(
            "indoor_model", "Indoor model", "Window light, natural look",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 125, maxIso = 6400, meterFace = true, faceTargetLuma = 0.52,
            focal = FocalIntent.Tele, flash = FlashNeed.DOWN, pictureControl = "Portrait", idealF = 1.8,
            tips = listOf("Model facing a window, or side-on to it for more shape", "Switch off mixed room lights if the colour looks odd"),
            colors = 0xFFE8D5C0 to 0xFF7A6A5A, emoji = "🪟", category = StyleCategory.PORTRAITS,
        ),
        Preset(
            "sunset", "Landscape sunset", "Rich colours, sky not blown out",
            ApertureChoice.MIDDLE_F8, minShutterSec = 1.0 / 20, maxIso = 400, meterFace = false, sceneTargetLuma = 0.34,
            maxClippedFraction = 0.004, whiteBalance = WhiteBalance.DAYLIGHT, flash = FlashNeed.DOWN, pictureControl = "Landscape",
            tips = listOf("Brace the camera or use a tripod", "White balance is set to Daylight so Auto doesn't wash out the warm colours"),
            colors = 0xFFFF8C42 to 0xFF5B2A86, emoji = "🌅", category = StyleCategory.PLACES,
        ),
        Preset(
            "landscape", "Landscape", "Sharp front to back",
            ApertureChoice.MIDDLE_F8, minShutterSec = 1.0 / 60, maxIso = 400, meterFace = false, sceneTargetLuma = 0.44,
            maxClippedFraction = 0.005, whiteBalance = WhiteBalance.DAYLIGHT,
            focal = FocalIntent.Wide, flash = FlashNeed.DOWN, pictureControl = "Landscape",
            tips = listOf("Focus about a third of the way into the scene", "Best in the first and last hour of sun"),
            colors = 0xFF7EC8E3 to 0xFF3A7D44, emoji = "🏞️", category = StyleCategory.PLACES,
        ),
        Preset(
            "kids", "Kids", "Freeze fast movement",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 500, maxIso = 6400, meterFace = true, faceTargetLuma = 0.56,
            focusMode = FocusMode.AF_C, flash = FlashNeed.DOWN, drive = DriveNeed.CONTINUOUS, pictureControl = "Standard", idealF = 2.8,
            tips = listOf("Get down to their eye level", "Hold the shutter for bursts; keep the best frame"),
            colors = 0xFFFFD166 to 0xFF06D6A0, emoji = "🧒", category = StyleCategory.ACTION,
        ),
        Preset(
            "party", "Party lights", "Moody, lights glow, background dark",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 60, maxIso = 6400, meterFace = true, faceTargetLuma = 0.48,
            sceneTargetLuma = 0.30, maxClippedFraction = 0.03,
            focal = FocalIntent.Tele, flash = FlashNeed.DOWN, pictureControl = "Standard", idealF = 1.8,
            tips = listOf("Keep string lights far behind your subject for round bokeh", "Some blown-out bulbs are expected and allowed"),
            colors = 0xFFB5179E to 0xFF3A0CA3, emoji = "🎉", category = StyleCategory.NIGHT,
        ),
        Preset(
            "night_portrait", "Night portrait", "Flash on the face, city lights behind",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 30, maxIso = 3200, meterFace = false, sceneTargetLuma = 0.22,
            maxClippedFraction = 0.03, flash = FlashNeed.UP, drive = DriveNeed.SINGLE, pictureControl = "Portrait", idealF = 1.8,
            tips = listOf("On the camera set flash mode to Slow sync, flash compensation −0.7", "Ask the model to hold still for about 1/30 s"),
            colors = 0xFF14213D to 0xFFFCA311, emoji = "🌃", category = StyleCategory.NIGHT,
        ),

        // ---- Portraits ----
        Preset(
            "headshot", "Close-up headshot", "Face fills the frame, eyes pin-sharp",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 200, maxIso = 1600, meterFace = true, faceTargetLuma = 0.57,
            focal = FocalIntent.Tele, flash = FlashNeed.DOWN, drive = DriveNeed.SINGLE, pictureControl = "Portrait", idealF = 2.8,
            tips = listOf("Zoom to 55mm and frame from the top of the head to the shoulders",
                "Use single-point AF on the eye nearest to you", "Shoot from slightly above eye level"),
            colors = 0xFFE6B89C to 0xFF9B5D4C, emoji = "🙂", category = StyleCategory.PORTRAITS,
        ),
        Preset(
            "full_length", "Full-length fashion", "Whole outfit in frame, background soft",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 250, maxIso = 1600, meterFace = true, faceTargetLuma = 0.56,
            focal = FocalIntent.Tele, flash = FlashNeed.DOWN, drive = DriveNeed.CONTINUOUS, pictureControl = "Portrait", idealF = 2.8,
            tips = listOf("Step back and stay at 55mm rather than zooming out: it flatters proportions",
                "Hold the camera at waist height so legs don't look shorter", "Keep a few metres between the model and the background"),
            colors = 0xFFD4A5A5 to 0xFF392F5A, emoji = "👗", category = StyleCategory.PORTRAITS,
        ),
        Preset(
            "traditional", "Bridal & traditional wear", "Rich fabric colours, gold detail kept",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 200, maxIso = 1600, meterFace = true, faceTargetLuma = 0.56,
            maxClippedFraction = 0.004, focal = FocalIntent.Tele, flash = FlashNeed.DOWN, pictureControl = "Portrait", idealF = 2.0,
            tips = listOf("Soft light (shade or a window) keeps jewellery from turning into white hot spots",
                "Highlights are protected strictly so gold, zari and white fabric keep their detail",
                "Take one frame wide for the full outfit, then close-ups of jewellery and mehndi"),
            colors = 0xFFC9184A to 0xFFFFB703, emoji = "👰", category = StyleCategory.PORTRAITS,
        ),
        Preset(
            "couple", "Couple portrait", "Both faces sharp, soft background",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 250, maxIso = 1600, meterFace = true, faceTargetLuma = 0.56,
            focal = FocalIntent.Tele, flash = FlashNeed.DOWN, drive = DriveNeed.CONTINUOUS, pictureControl = "Portrait", idealF = 2.8,
            tips = listOf("Keep both faces the same distance from the camera so both are sharp",
                "Ask them to touch foreheads or look at each other: candid moments beat stiff poses", "Shoot short bursts"),
            colors = 0xFFFF758F to 0xFF6A4C93, emoji = "💑", category = StyleCategory.PORTRAITS,
        ),
        Preset(
            "backlit", "Backlit rim light", "Sun behind, glowing outline, bright face",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 250, maxIso = 1600, meterFace = true, faceTargetLuma = 0.60,
            whiteBalance = WhiteBalance.CLOUDY, focal = FocalIntent.Tele, flash = FlashNeed.DOWN, pictureControl = "Portrait", idealF = 2.0,
            tips = listOf("Put the sun directly behind the head so the hair glows",
                "The app exposes for the face and lets the sky go bright", "Use the lens hood; a white card in front fills the face"),
            colors = 0xFFFFD6A5 to 0xFFFF6B6B, emoji = "✨", category = StyleCategory.PORTRAITS,
        ),
        Preset(
            "high_key", "High-key", "Bright, airy, light background",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 200, maxIso = 1600, meterFace = true, faceTargetLuma = 0.70,
            sceneTargetLuma = 0.62, maxClippedFraction = 0.02, focal = FocalIntent.Tele, flash = FlashNeed.DOWN,
            pictureControl = "Portrait", idealF = 2.8,
            tips = listOf("Use a white wall or bright sky as the background", "Light clothes and soft front light work best",
                "Skin is exposed brighter on purpose; the background may go pure white"),
            colors = 0xFFFFFFFF to 0xFFD9E4F5, emoji = "🤍", category = StyleCategory.PORTRAITS,
        ),
        Preset(
            "low_key", "Low-key dramatic", "One light, deep shadows, dark background",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 125, maxIso = 1600, meterFace = true, faceTargetLuma = 0.42,
            sceneTargetLuma = 0.20, maxClippedFraction = 0.004, focal = FocalIntent.Tele, flash = FlashNeed.DOWN,
            pictureControl = "Portrait", idealF = 2.8,
            tips = listOf("One light from the side (a window with the room lights off) and a dark background",
                "Face is exposed darker on purpose to keep the mood", "Dark clothes help the face stand out"),
            colors = 0xFF3A3A3A to 0xFF0B0B0B, emoji = "🌑", category = StyleCategory.PORTRAITS,
        ),
        Preset(
            "bw_portrait", "Black & white portrait", "Classic monochrome, strong contrast",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 200, maxIso = 3200, meterFace = true, faceTargetLuma = 0.52,
            focal = FocalIntent.Tele, flash = FlashNeed.DOWN, pictureControl = "Monochrome", idealF = 2.0,
            tips = listOf("Set Picture Control to Monochrome so the JPEG is black and white",
                "Shoot RAW+FINE: the RAW keeps the colour in case you change your mind", "Side light and texture look great in mono"),
            colors = 0xFFBDBDBD to 0xFF212121, emoji = "🖤", category = StyleCategory.PORTRAITS,
        ),
        Preset(
            "environmental", "Environmental portrait", "Person in their place, both sharp",
            ApertureChoice.MIDDLE_F8, minShutterSec = 1.0 / 125, maxIso = 3200, meterFace = true, faceTargetLuma = 0.54,
            focal = FocalIntent.Exactly(24.0), flash = FlashNeed.DOWN, pictureControl = "Standard",
            tips = listOf("Show where they work or live: a shop, studio, kitchen or field",
                "Place the person off-centre and let the surroundings tell the story", "f/8 at 24mm keeps person and place sharp"),
            colors = 0xFF8D6E63 to 0xFF33691E, emoji = "🧑‍🍳", category = StyleCategory.PORTRAITS,
        ),

        // ---- People ----
        Preset(
            "golden_hour_portrait", "Golden hour portrait", "Warm glow, sun in the hair",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 250, maxIso = 1600, meterFace = true, faceTargetLuma = 0.60,
            whiteBalance = WhiteBalance.CLOUDY, focal = FocalIntent.Tele, flash = FlashNeed.DOWN, pictureControl = "Portrait", idealF = 2.0,
            tips = listOf("Last hour before sunset: put the low sun behind the model", "A reflector or white card in front lights the face",
                "White balance is set to Cloudy to keep it warm"),
            colors = 0xFFFFB347 to 0xFFE0607E, emoji = "🌇", category = StyleCategory.PORTRAITS,
        ),
        Preset(
            "group", "Group photo", "Everyone sharp, nobody blinking",
            ApertureChoice.MIDDLE_F8, minShutterSec = 1.0 / 125, maxIso = 3200, meterFace = true, faceTargetLuma = 0.55,
            focal = FocalIntent.Exactly(24.0), drive = DriveNeed.CONTINUOUS, pictureControl = "Standard",
            tips = listOf("Line everyone up so faces are about the same distance from you", "Take 3–5 frames: someone always blinks",
                "Open shade gives even light on every face"),
            colors = 0xFF8EC5FC to 0xFFE0C3FC, emoji = "👨‍👩‍👧‍👦", category = StyleCategory.PEOPLE,
        ),
        Preset(
            "silhouette", "Silhouette", "Dark shape against a bright sky",
            ApertureChoice.MIDDLE_F8, minShutterSec = 1.0 / 250, maxIso = 400, meterFace = false, sceneTargetLuma = 0.55,
            maxClippedFraction = 0.01, whiteBalance = WhiteBalance.DAYLIGHT, flash = FlashNeed.DOWN, pictureControl = "Landscape",
            meterBackground = true,
            tips = listOf("Put the person against the brightest part of the sky", "Side profiles and clear shapes (arms out, jumping) read best",
                "The app exposes for the sky, so the person goes dark on purpose"),
            colors = 0xFFFF7E5F to 0xFF2C1A3A, emoji = "🧘", category = StyleCategory.PEOPLE,
        ),
        // ---- Places ----
        Preset(
            "architecture", "Architecture", "Straight lines, lots of detail",
            ApertureChoice.MIDDLE_F8, minShutterSec = 1.0 / 60, maxIso = 800, meterFace = false, sceneTargetLuma = 0.46,
            maxClippedFraction = 0.005, focal = FocalIntent.Wide, flash = FlashNeed.DOWN, pictureControl = "Standard",
            tips = listOf("Keep the camera level so buildings don't lean", "Step back rather than tilting the camera up",
                "Side light in the morning or evening shows texture"),
            colors = 0xFFBDC3C7 to 0xFF2C3E50, emoji = "🏛️", category = StyleCategory.PLACES,
        ),
        Preset(
            "street", "Street & travel", "Candid moments, sharp and quick",
            ApertureChoice.MIDDLE_F8, minShutterSec = 1.0 / 250, maxIso = 3200, meterFace = false, sceneTargetLuma = 0.44,
            focal = FocalIntent.Exactly(24.0), flash = FlashNeed.DOWN, drive = DriveNeed.SINGLE, pictureControl = "Standard",
            tips = listOf("f/8 at 24mm keeps most of the scene sharp, so you can shoot fast", "Find good light or a backdrop and wait for people to walk in"),
            colors = 0xFFFFE259 to 0xFF4B4B4B, emoji = "🚶", category = StyleCategory.PLACES,
        ),
        Preset(
            "beach_snow", "Beach & snow", "Bright scene that stays white, not grey",
            ApertureChoice.MIDDLE_F8, minShutterSec = 1.0 / 250, maxIso = 200, meterFace = false, sceneTargetLuma = 0.62,
            maxClippedFraction = 0.02, whiteBalance = WhiteBalance.DAYLIGHT, flash = FlashNeed.DOWN, pictureControl = "Landscape",
            tips = listOf("Cameras usually make snow and sand grey; this style exposes brighter on purpose",
                "Faces in harsh sun: use the Outdoor model style instead"),
            colors = 0xFFE0F7FA to 0xFF4FC3F7, emoji = "🏖️", category = StyleCategory.PLACES,
        ),
        // ---- Action ----
        Preset(
            "sports", "Sports", "Freeze the action",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 1000, maxIso = 6400, meterFace = true, faceTargetLuma = 0.52,
            focusMode = FocusMode.AF_C, focal = FocalIntent.Tele, flash = FlashNeed.DOWN, drive = DriveNeed.CONTINUOUS,
            pictureControl = "Standard", idealF = 2.8,
            tips = listOf("Half-press to let AF-C track the player, then shoot bursts", "Anticipate: pre-focus where the action will be"),
            colors = 0xFF56AB2F to 0xFFA8E063, emoji = "⚽", category = StyleCategory.ACTION,
        ),
        Preset(
            "pets", "Pets", "Sharp eyes, no motion blur",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 1000, maxIso = 6400, meterFace = false, sceneTargetLuma = 0.46,
            focusMode = FocusMode.AF_C, focal = FocalIntent.Tele, flash = FlashNeed.DOWN, drive = DriveNeed.CONTINUOUS,
            pictureControl = "Standard", idealF = 2.8,
            tips = listOf("Get down to their eye level and focus on the nearest eye", "A squeak or treat gets the ears up",
                "Face detection is for people, so the app exposes for the centre of the frame"),
            colors = 0xFFD7A86E to 0xFF8B5E3C, emoji = "🐶", category = StyleCategory.ACTION,
        ),
        Preset(
            "stage", "Stage & events", "Performers under stage lights",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 250, maxIso = 6400, meterFace = true, faceTargetLuma = 0.50,
            maxClippedFraction = 0.03, focusMode = FocusMode.AF_C, focal = FocalIntent.Tele, flash = FlashNeed.DOWN,
            pictureControl = "Standard", idealF = 1.8,
            tips = listOf("Stage lights change fast: the app re-adjusts after every shot", "No flash: it flattens stage lighting and distracts performers"),
            colors = 0xFF7F00FF to 0xFFE100FF, emoji = "🎤", category = StyleCategory.ACTION,
        ),
        // ---- Night ----
        Preset(
            "night_city", "Night city (tripod)", "Glowing lights, clean low-ISO detail",
            ApertureChoice.MIDDLE_F8, minShutterSec = 15.0, maxIso = 200, meterFace = false, sceneTargetLuma = 0.30,
            maxClippedFraction = 0.03, flash = FlashNeed.DOWN, drive = DriveNeed.TIMER, focal = FocalIntent.Wide, pictureControl = "Landscape",
            tips = listOf("Tripod required: exposures run for several seconds", "Turn VR off on the lens when on a tripod",
                "Blue hour (just after sunset) gives the best sky"),
            colors = 0xFF0F2027 to 0xFF2C5364, emoji = "🌉", category = StyleCategory.NIGHT,
        ),
        // ---- Close-up ----
        Preset(
            "food", "Food", "Appetising, soft background",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 60, maxIso = 1600, meterFace = false, sceneTargetLuma = 0.52,
            focal = FocalIntent.Tele, flash = FlashNeed.DOWN, pictureControl = "Vivid", idealF = 2.8,
            tips = listOf("Window light from the side or behind the plate", "At 55mm, get as close as the lens focuses (about 25 cm)",
                "Shoot from 45° for most dishes, straight down for flat ones"),
            colors = 0xFFF7971E to 0xFFFFD200, emoji = "🍜", category = StyleCategory.CLOSE_UP,
        ),
        Preset(
            "flowers", "Flowers & nature close-up", "Detail with a blurred background",
            ApertureChoice.WIDEST, minShutterSec = 1.0 / 250, maxIso = 800, meterFace = false, sceneTargetLuma = 0.46,
            maxClippedFraction = 0.005, focal = FocalIntent.Tele, flash = FlashNeed.DOWN, pictureControl = "Vivid", idealF = 2.8,
            tips = listOf("At 55mm, get as close as the lens focuses (about 25 cm)", "Choose a flower with nothing close behind it",
                "Wait for the wind to drop"),
            colors = 0xFFFF9A9E to 0xFFFAD0C4, emoji = "🌸", category = StyleCategory.CLOSE_UP,
        ),
        Preset(
            "product", "Product", "Clean, bright, everything sharp",
            ApertureChoice.MIDDLE_F8, minShutterSec = 1.0 / 60, maxIso = 400, meterFace = false, sceneTargetLuma = 0.56,
            maxClippedFraction = 0.02, focal = FocalIntent.Exactly(40.0), flash = FlashNeed.DOWN, pictureControl = "Standard",
            tips = listOf("White paper curved up behind the product as a seamless background", "One big window as the light, white card opposite to fill shadows",
                "Tripod if you have one"),
            colors = 0xFFF5F7FA to 0xFFC3CFE2, emoji = "📦", category = StyleCategory.CLOSE_UP,
        ),
    )

    /**
     * Builds a preset from your own reference photo: its EXIF says how it was shot,
     * its brightness says how bright the subject should look.
     *
     * @param refFocal35mm 35mm-equivalent focal length from EXIF, if present. Gives the framing to copy.
     */
    fun fromReference(
        analysis: ShotAnalysis,
        refF: Double?,
        refShutterSec: Double?,
        refFocal35mm: Double? = null,
        refFlashFired: Boolean? = null,
        refBlurDiameterMm: Double? = null,
        title: String = "My reference",
    ): Preset {
        val hasFace = analysis.faceMeanLuma != null
        val shutterIntent = refShutterSec?.let { t -> if (t <= 1.0 / 30) t else 1.0 / 30 } ?: (1.0 / 125)
        val tips = buildList {
            refShutterSec?.let { if (it > 1.0 / 30) add("The reference used a slow ${Exposure.formatShutter(it)} shutter: use a tripod and set it in M yourself") }
        }
        return Preset(
            id = "reference", title = title, subtitle = "Matched to your photo",
            aperture = if (refF != null && refF >= 7.0) ApertureChoice.MIDDLE_F8 else ApertureChoice.WIDEST,
            fixedF = refF,
            minShutterSec = shutterIntent,
            maxIso = 3200,
            meterFace = hasFace,
            faceTargetLuma = analysis.faceMeanLuma ?: 0.55,
            sceneTargetLuma = analysis.centerMeanLuma,
            maxClippedFraction = maxOf(0.004, analysis.clippedFraction * 1.5),
            focal = refFocal35mm?.let { FocalIntent.Exactly(it / DX_CROP) } ?: FocalIntent.Any,
            flash = when (refFlashFired) { true -> FlashNeed.UP; false -> FlashNeed.DOWN; null -> FlashNeed.ANY },
            idealF = refF,
            tips = tips,
            colors = 0xFF444444 to 0xFF999999, emoji = "🖼️",
            category = StyleCategory.MINE, fromReference = true, refBlurDiameterMm = refBlurDiameterMm,
        )
    }

    /** Pick the camera's aperture value for a preset from the values available at the current zoom. */
    fun chooseAperture(p: Preset, allowedFRaw: List<Long>): Long? {
        if (allowedFRaw.isEmpty()) return null
        p.fixedF?.let { f -> return allowedFRaw.minBy { abs(Exposure.log2(Exposure.fNumber(it) / f)) } }
        return when (p.aperture) {
            ApertureChoice.WIDEST -> allowedFRaw.min()
            ApertureChoice.MIDDLE_F8 -> allowedFRaw.minBy { abs(Exposure.fNumber(it) - 8.0) }
        }
    }
}
