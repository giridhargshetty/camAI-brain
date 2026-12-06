package com.camlink.analysis

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.camlink.CrashLog
import com.camlink.core.analysis.Box
import com.camlink.core.analysis.FaceGeometry
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenter
import java.io.Closeable

/** What MediaPipe found in one photo. [labels] is one SegLabel per pixel at the bitmap's size. */
data class SceneDetection(val face: FaceGeometry?, val labels: ByteArray?, val faceCount: Int = if (face != null) 1 else 0)

/**
 * MediaPipe Face Landmarker + multiclass selfie segmenter, both on-device.
 * If a model fails to load, that part is skipped and the app falls back to the basic face detector.
 * Not thread-safe internally, so [detect] is synchronized.
 */
class SceneModels(context: Context) : Closeable {
    private val landmarker: FaceLandmarker? = runCatching {
        FaceLandmarker.createFromOptions(
            context,
            FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("models/face_landmarker.task").build())
                .setRunningMode(RunningMode.IMAGE)
                .setNumFaces(4)
                .setMinFaceDetectionConfidence(0.4f)
                .build(),
        )
    }.onFailure { Log.w(TAG, "Face landmarker unavailable", it) }.getOrNull()

    private val segmenter: ImageSegmenter? = runCatching {
        ImageSegmenter.createFromOptions(
            context,
            ImageSegmenter.ImageSegmenterOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("models/selfie_multiclass_256x256.tflite").build())
                .setRunningMode(RunningMode.IMAGE)
                .setOutputCategoryMask(true)
                .setOutputConfidenceMasks(false)
                .build(),
        )
    }.onFailure { Log.w(TAG, "Segmenter unavailable", it) }.getOrNull()

    val available: Boolean get() = landmarker != null || segmenter != null

    /** [bitmap] must be ARGB_8888. */
    @Synchronized
    fun detect(bitmap: Bitmap): SceneDetection {
        val w = bitmap.width
        val h = bitmap.height
        // MediaPipe recycles the bitmap it wraps when the image is closed, so give it its own copy:
        // the caller still draws [bitmap] as the preview (drawing a recycled bitmap crashes the app).
        val own = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return SceneDetection(null, null)
        val image = BitmapImageBuilder(own).build()

        var faceCount = 0
        val face = landmarker?.let { lm ->
            CrashLog.stage("mediapipe: face landmarks on ${w}x$h photo")
            runCatching {
                // Biggest face = the subject.
                lm.detect(image).faceLandmarks().also { faceCount = it.size }.maxByOrNull { pts ->
                    (pts.maxOf { it.x() } - pts.minOf { it.x() }) * (pts.maxOf { it.y() } - pts.minOf { it.y() })
                }?.let { pts ->
                    val box = Box(
                        (pts.minOf { it.x() } * w).toInt(), (pts.minOf { it.y() } * h).toInt(),
                        (pts.maxOf { it.x() } * w).toInt(), (pts.maxOf { it.y() } * h).toInt(),
                    )
                    // Nose line: between the nose tip (1) and the point between the eyes (168).
                    val splitX = ((pts[NOSE_TIP].x() + pts[BETWEEN_EYES].x()) / 2 * w).toInt()
                    FaceGeometry(box, splitX)
                }
            }.onFailure { Log.w(TAG, "Face landmarks failed", it) }.getOrNull()
        }

        val labels = segmenter?.let { seg ->
            CrashLog.stage("mediapipe: background segmentation on ${w}x$h photo")
            runCatching {
                val mask = seg.segment(image).categoryMask().orElse(null) ?: return@runCatching null
                val buf = ByteBufferExtractor.extract(mask)
                val mw = mask.width
                val mh = mask.height
                val raw = ByteArray(buf.remaining()).also { buf.get(it) }
                if (mw == w && mh == h) raw else rescale(raw, mw, mh, w, h)
            }.onFailure { Log.w(TAG, "Segmentation failed", it) }.getOrNull()
        }
        image.close()
        if (!own.isRecycled) own.recycle()
        CrashLog.done()
        return SceneDetection(face, labels, faceCount)
    }

    /** Nearest-neighbour resize, in case the mask comes back at model resolution. */
    private fun rescale(src: ByteArray, sw: Int, sh: Int, dw: Int, dh: Int): ByteArray {
        val out = ByteArray(dw * dh)
        for (y in 0 until dh) {
            val sy = (y * sh / dh).coerceAtMost(sh - 1) * sw
            for (x in 0 until dw) out[y * dw + x] = src[sy + (x * sw / dw).coerceAtMost(sw - 1)]
        }
        return out
    }

    override fun close() {
        runCatching { landmarker?.close() }
        runCatching { segmenter?.close() }
    }

    private companion object {
        const val TAG = "SceneModels"
        const val NOSE_TIP = 1
        const val BETWEEN_EYES = 168
    }
}
