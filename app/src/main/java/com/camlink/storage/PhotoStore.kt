package com.camlink.storage

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import java.io.File

/** A photo CamLink saved on the phone. */
data class LocalFile(val name: String, val uri: Uri, val isRaw: Boolean, val sizeBytes: Long)

/** One shot on the phone: its FINE (JPEG) and/or RAW file. */
data class LocalGroup(val name: String, val jpeg: LocalFile?, val raw: LocalFile?) {
    val tag: String get() = listOfNotNull(raw?.let { "RAW" }, jpeg?.let { "FINE" }).joinToString("+")
}

/** Saves imported photos to Pictures/CamLink and keeps per-style sample images. */
class PhotoStore(private val context: Context) {

    /** Saves to Pictures/CamLink. RAW files go to Download/CamLink if the phone won't file NEF under Pictures. */
    fun saveToGallery(filename: String, bytes: ByteArray, raw: Boolean): Uri? {
        val images = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val mime = if (raw) "image/x-nikon-nef" else "image/jpeg"
        return runCatching { insert(images, filename, mime, "Pictures/CamLink", bytes) }.getOrNull()
            ?: if (raw) insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), filename, mime, "Download/CamLink", bytes)
            else null
    }

    private fun insert(collection: Uri, filename: String, mime: String, path: String, bytes: ByteArray): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, path)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values) ?: return null
        try {
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("Can't write $filename")
        } catch (e: Exception) {
            resolver.delete(uri, null, null); throw e
        }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }

    /**
     * Photos CamLink saved, newest first. Android only shows an app its own files without extra
     * permission, so photos saved before CamLink was uninstalled and reinstalled won't appear here.
     */
    fun listLocal(): List<LocalGroup> {
        val files = ArrayList<LocalFile>()
        fun query(collection: Uri, path: String) {
            val cols = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE)
            runCatching {
                context.contentResolver.query(
                    collection, cols, "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("$path%"),
                    "${MediaStore.MediaColumns.DATE_ADDED} DESC",
                )?.use { c ->
                    while (c.moveToNext()) {
                        val name = c.getString(1) ?: continue
                        val raw = name.endsWith(".NEF", true)
                        if (!raw && !name.endsWith(".JPG", true) && !name.endsWith(".JPEG", true)) continue
                        files += LocalFile(name, ContentUris.withAppendedId(collection, c.getLong(0)), raw, c.getLong(2))
                    }
                }
            }
        }
        query(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), "Pictures/CamLink")
        query(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), "Download/CamLink")
        val groups = LinkedHashMap<String, Pair<LocalFile?, LocalFile?>>()
        for (f in files) {
            val key = f.name.substringBeforeLast('.').uppercase()
            val (j, r) = groups[key] ?: (null to null)
            groups[key] = if (f.isRaw) j to (r ?: f) else (j ?: f) to r
        }
        return groups.map { (_, v) -> LocalGroup((v.first ?: v.second)!!.name.substringBeforeLast('.'), v.first, v.second) }
    }

    /** Small preview of a saved photo; for RAW, the JPEG preview embedded in the NEF. */
    fun localThumbnail(f: LocalFile, sizePx: Int = 360): Bitmap? {
        val r = context.contentResolver
        if (!f.isRaw) runCatching { return r.loadThumbnail(f.uri, Size(sizePx, sizePx), null) }
        runCatching {
            r.openInputStream(f.uri)?.use { ExifInterface(it).thumbnailBitmap }?.let { return it }
        }
        return runCatching {
            r.openInputStream(f.uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 8 }) }
        }.getOrNull()
    }

    private val samplesDir get() = File(context.filesDir, "samples").apply { mkdirs() }

    fun sampleFile(presetId: String): File? = File(samplesDir, "$presetId.jpg").takeIf { it.exists() }

    fun setSample(presetId: String, uri: Uri) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            File(samplesDir, "$presetId.jpg").outputStream().use { input.copyTo(it) }
        }
    }

    /** Bundled sample from assets/samples/<id>.jpg, if you added one. */
    fun bundledSample(presetId: String): ByteArray? =
        runCatching { context.assets.open("samples/$presetId.jpg").use { it.readBytes() } }.getOrNull()

    fun readUri(uri: Uri): ByteArray? = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
}
