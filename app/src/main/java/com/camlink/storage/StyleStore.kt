package com.camlink.storage

import android.content.Context
import com.camlink.core.presets.ApertureChoice
import com.camlink.core.presets.DriveNeed
import com.camlink.core.presets.FlashNeed
import com.camlink.core.presets.FocalIntent
import com.camlink.core.presets.FocusMode
import com.camlink.core.presets.Preset
import com.camlink.core.presets.StyleCategory
import com.camlink.core.presets.WhiteBalance
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Your own styles, made from example photos, kept in the app's private storage. */
class StyleStore(context: Context) {
    private val dir = File(context.filesDir, "my_styles").apply { mkdirs() }
    private val index = File(dir, "styles.json")

    fun load(): List<Preset> = runCatching {
        val arr = JSONArray(index.readText())
        List(arr.length()) { fromJson(arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    fun imageFile(id: String) = File(dir, "$id.jpg")

    fun save(p: Preset, exampleJpeg: ByteArray?): Preset {
        val saved = p.copy(id = "mine_${System.currentTimeMillis()}")
        exampleJpeg?.let { imageFile(saved.id).writeBytes(it) }
        write(load() + saved)
        return saved
    }

    fun delete(id: String) {
        write(load().filterNot { it.id == id })
        imageFile(id).delete()
    }

    private fun write(list: List<Preset>) {
        val arr = JSONArray()
        list.forEach { arr.put(toJson(it)) }
        index.writeText(arr.toString())
    }

    private fun toJson(p: Preset) = JSONObject().apply {
        put("id", p.id); put("title", p.title); put("subtitle", p.subtitle)
        put("aperture", p.aperture.name); p.fixedF?.let { put("fixedF", it) }
        put("minShutterSec", p.minShutterSec); put("maxIso", p.maxIso)
        put("meterFace", p.meterFace); put("faceTargetLuma", p.faceTargetLuma); put("sceneTargetLuma", p.sceneTargetLuma)
        put("maxClippedFraction", p.maxClippedFraction)
        put("whiteBalance", p.whiteBalance.name); put("focusMode", p.focusMode.name)
        when (val f = p.focal) {
            is FocalIntent.Exactly -> put("focalMm", f.mm)
            FocalIntent.Tele -> put("focal", "TELE")
            FocalIntent.Wide -> put("focal", "WIDE")
            FocalIntent.Any -> put("focal", "ANY")
        }
        put("flash", p.flash.name); put("drive", p.drive.name)
        p.pictureControl?.let { put("pictureControl", it) }
        p.idealF?.let { put("idealF", it) }
        put("tips", JSONArray(p.tips))
        put("meterBackground", p.meterBackground)
        p.refBlurDiameterMm?.let { put("refBlurDiameterMm", it) }
    }

    private fun fromJson(o: JSONObject): Preset {
        fun optD(k: String) = if (o.has(k)) o.getDouble(k) else null
        val tips = o.optJSONArray("tips")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList()
        return Preset(
            id = o.getString("id"), title = o.getString("title"), subtitle = o.optString("subtitle", "My style"),
            aperture = ApertureChoice.valueOf(o.optString("aperture", "WIDEST")), fixedF = optD("fixedF"),
            minShutterSec = o.getDouble("minShutterSec"), maxIso = o.getLong("maxIso"),
            meterFace = o.getBoolean("meterFace"), faceTargetLuma = o.getDouble("faceTargetLuma"), sceneTargetLuma = o.getDouble("sceneTargetLuma"),
            maxClippedFraction = o.getDouble("maxClippedFraction"),
            whiteBalance = WhiteBalance.valueOf(o.optString("whiteBalance", "AUTO")),
            focusMode = FocusMode.valueOf(o.optString("focusMode", "AF_S")),
            focal = optD("focalMm")?.let { FocalIntent.Exactly(it) } ?: when (o.optString("focal")) {
                "TELE" -> FocalIntent.Tele; "WIDE" -> FocalIntent.Wide; else -> FocalIntent.Any
            },
            flash = FlashNeed.valueOf(o.optString("flash", "ANY")), drive = DriveNeed.valueOf(o.optString("drive", "ANY")),
            pictureControl = if (o.has("pictureControl")) o.getString("pictureControl") else null,
            idealF = optD("idealF"), tips = tips,
            colors = 0xFF444444 to 0xFF999999, emoji = "🖼️",
            category = StyleCategory.MINE, meterBackground = o.optBoolean("meterBackground", false),
            fromReference = true, refBlurDiameterMm = optD("refBlurDiameterMm"),
        )
    }
}
