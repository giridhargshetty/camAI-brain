package com.camlink.analysis

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Matrix
import android.graphics.PointF
import android.media.FaceDetector
import androidx.exifinterface.media.ExifInterface
import com.camlink.core.analysis.Box
import com.camlink.core.analysis.LumaAnalyzer
import com.camlink.core.analysis.ShotAnalysis
import com.camlink.core.rules.ShotExposure
import java.io.ByteArrayInputStream

/** Lens/flash facts from EXIF. [focal35mm] is the 35mm-equivalent focal length, if recorded. */
data class LensFacts(val focalMm: Double?, val focal35mm: Double?, val flashFired: Boolean?)

data class AnalyzedImage(
    val analysis: ShotAnalysis,
    val preview: Bitmap,
    val exposure: ShotExposure,
    val lens: LensFacts = LensFacts(null, null, null),
    /** Faces found (the analysis uses the largest). */
    val faceCount: Int = 0,
    /** Linear red ÷ blue over the frame: colour of the light. */
    val warmth: Double? = null,
    /** Mean brightness (0–1) of the top quarter of the frame. */
    val topLuma: Double? = null,
    /** Where the photo is sharpest compared with the face. */
    val focus: com.camlink.core.analysis.FocusMeasure? = null,
)

/** Decodes a JPEG, finds the main face and measures brightness. Runs off the main thread. */
object BitmapAnalyzer {
    private const val MAX_SIDE = 1024

    /**
     * @param models MediaPipe models; when null or unavailable, the basic Android face detector is used
     * and there is no subject/background split or light-direction reading.
     */
    fun analyze(jpeg: ByteArray, models: SceneModels? = null): AnalyzedImage? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: return null

        val exif = runCatching { ExifInterface(ByteArrayInputStream(jpeg)) }.getOrNull()
        val upright = rotate(decoded, exif?.rotationDegrees ?: 0)
        // FaceDetector needs an even width.
        val bmp = if (upright.width % 2 == 1) Bitmap.createBitmap(upright, 0, 0, upright.width - 1, upright.height) else upright

        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val luma = ByteArray(w * h)
        val lin = DoubleArray(256) { com.camlink.core.exposure.Exposure.srgbToLinear(it / 255.0) }
        var sumR = 0.0; var sumB = 0.0; var topSum = 0L
        val topEnd = (h / 4) * w
        for (i in px.indices) {
            val c = px[i]
            val r = (c shr 16) and 0xFF
            val b = c and 0xFF
            val y = (0.2126 * r + 0.7152 * ((c shr 8) and 0xFF) + 0.0722 * b).toInt().coerceIn(0, 255)
            luma[i] = y.toByte()
            // Ignore blown and black pixels for colour: they carry no colour information.
            if (y in 8..247) { sumR += lin[r]; sumB += lin[b] }
            if (i < topEnd) topSum += y
        }
        val warmth = if (sumB > 0) sumR / sumB else null
        val topLuma = if (topEnd > 0) topSum / 255.0 / topEnd else null

        val scene = models?.takeIf { it.available }?.let { runCatching { it.detect(bmp) }.getOrNull() }
        var faceCount = scene?.faceCount ?: 0
        val faceBox = scene?.face?.box ?: if (scene?.labels == null) findFace(bmp)?.also { (_, n) -> faceCount = n }?.first else null
        val analysis = LumaAnalyzer.analyze(luma, w, h, faceBox, scene?.labels, scene?.face?.splitX)
        return AnalyzedImage(
            analysis, overlay(bmp, analysis.face, scene?.face?.splitX), readExposure(exif), readLens(exif),
            faceCount = if (analysis.face != null) maxOf(1, faceCount) else 0, warmth = warmth, topLuma = topLuma,
            focus = runCatching { com.camlink.core.analysis.Sharpness.measure(luma, w, h, analysis.face) }.getOrNull(),
        )
    }

    fun readExposure(exif: ExifInterface?): ShotExposure {
        if (exif == null) return ShotExposure(null, null, null)
        val t = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, -1.0).takeIf { it > 0 }
        val f = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, -1.0).takeIf { it > 0 }
        val iso = exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, -1).takeIf { it > 0 }?.toLong()
        return ShotExposure(t, f, iso)
    }

    fun readLens(exif: ExifInterface?): LensFacts {
        if (exif == null) return LensFacts(null, null, null)
        val focal = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, -1.0).takeIf { it > 0 }
        val f35 = exif.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, -1).takeIf { it > 0 }?.toDouble()
        val flash = exif.getAttributeInt(ExifInterface.TAG_FLASH, -1).takeIf { it >= 0 }?.let { (it and 1) == 1 }
        return LensFacts(focal, f35, flash)
    }

    /** Draws what the app measured: face box and the nose line used for left/right light. */
    private fun overlay(b: Bitmap, face: Box?, splitX: Int?): Bitmap {
        if (face == null) return b
        val out = b.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val p = Paint().apply { style = Paint.Style.STROKE; strokeWidth = maxOf(2f, out.width / 300f); color = Color.CYAN; isAntiAlias = true }
        c.drawRect(face.left.toFloat(), face.top.toFloat(), face.right.toFloat(), face.bottom.toFloat(), p)
        splitX?.let { c.drawLine(it.toFloat(), face.top.toFloat(), it.toFloat(), face.bottom.toFloat(), p.apply { alpha = 150 }) }
        return out
    }

    private fun rotate(b: Bitmap, degrees: Int): Bitmap =
        if (degrees == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)

    /** Largest face, reduced to the skin area (forehead to chin, between the cheeks). */
    /** Largest face (reduced to the skin area) and how many faces were found. */
    private fun findFace(b: Bitmap): Pair<Box, Int>? {
        val rgb565 = b.copy(Bitmap.Config.RGB_565, false) ?: return null
        val faces = arrayOfNulls<FaceDetector.Face>(5)
        val n = runCatching { FaceDetector(rgb565.width, rgb565.height, faces.size).findFaces(rgb565, faces) }.getOrDefault(0)
        rgb565.recycle()
        val good = faces.take(n).filterNotNull().filter { it.confidence() >= 0.3f }
        val face = good.maxByOrNull { it.eyesDistance() } ?: return null
        val mid = PointF().also { face.getMidPoint(it) }
        val e = face.eyesDistance()
        return Box(
            (mid.x - 0.9f * e).toInt(),
            (mid.y - 0.4f * e).toInt(),
            (mid.x + 0.9f * e).toInt(),
            (mid.y + 1.3f * e).toInt(),
        ) to good.size
    }
}
