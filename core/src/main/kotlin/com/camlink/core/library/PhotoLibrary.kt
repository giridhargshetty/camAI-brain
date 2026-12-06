package com.camlink.core.library

import com.camlink.core.ptp.ObjectInfo
import com.camlink.core.ptp.PtpFormat

/** One file on the camera card. */
data class CardFile(val handle: Long, val info: ObjectInfo)

/**
 * One shot: the JPEG and/or RAW the camera wrote for it (RAW+FINE gives DSC_1234.JPG + DSC_1234.NEF).
 */
data class PhotoGroup(val key: String, val name: String, val jpeg: CardFile?, val raw: CardFile?) {
    val hasJpeg get() = jpeg != null
    val hasRaw get() = raw != null
    /** File to take the thumbnail from: the JPEG if there is one. */
    val preview: CardFile get() = jpeg ?: raw!!
    val captureDate: String get() = (jpeg ?: raw)!!.info.captureDate
    /** Tag shown on the photo, e.g. "RAW+FINE". */
    val tag: String get() = listOfNotNull(raw?.let { "RAW" }, jpeg?.let { "FINE" }).joinToString("+")
}

object PhotoLibrary {
    /** Pairs JPEG and RAW files of the same shot; skips folders and other file types. Keeps input order. */
    fun group(files: List<CardFile>): List<PhotoGroup> {
        val out = LinkedHashMap<String, Pair<CardFile?, CardFile?>>()
        for (f in files) {
            if (f.info.format == PtpFormat.ASSOCIATION) continue
            val isJ = f.info.isJpeg
            val isR = f.info.isRaw
            if (!isJ && !isR) continue
            val key = "${f.info.parent}/${f.info.filename.substringBeforeLast('.').uppercase()}"
            val (j, r) = out[key] ?: (null to null)
            out[key] = if (isJ) (j ?: f) to r else j to (r ?: f)
        }
        return out.map { (k, v) ->
            PhotoGroup(k, (v.first ?: v.second)!!.info.filename.substringBeforeLast('.'), v.first, v.second)
        }
    }
}
