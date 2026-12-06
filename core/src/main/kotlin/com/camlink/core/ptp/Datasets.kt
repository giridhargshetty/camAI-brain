package com.camlink.core.ptp

data class DeviceInfo(
    val standardVersion: Int,
    val vendorExtensionId: Long,
    val vendorExtensionDesc: String,
    val operations: Set<Int>,
    val events: Set<Int>,
    val properties: Set<Int>,
    val manufacturer: String,
    val model: String,
    val deviceVersion: String,
    val serialNumber: String,
) {
    companion object {
        fun parse(data: ByteArray): DeviceInfo {
            val r = PtpReader(data)
            val std = r.u16()
            val vendorId = r.u32()
            r.u16() // vendor extension version
            val vendorDesc = r.string()
            r.u16() // functional mode
            val ops = r.u16Array().toSet()
            val events = r.u16Array().toSet()
            val props = r.u16Array().toSet()
            r.u16Array() // capture formats
            r.u16Array() // image formats
            return DeviceInfo(
                standardVersion = std,
                vendorExtensionId = vendorId,
                vendorExtensionDesc = vendorDesc,
                operations = ops,
                events = events,
                properties = props,
                manufacturer = r.string(),
                model = r.string(),
                deviceVersion = r.string(),
                serialNumber = r.string(),
            )
        }
    }
}

sealed interface PropForm {
    data object None : PropForm
    data class Range(val min: Long, val max: Long, val step: Long) : PropForm
    data class Enumeration(val values: List<Long>) : PropForm
}

data class PropDesc(
    val code: Int,
    val dataType: Int,
    val writable: Boolean,
    val factoryDefault: Long,
    val current: Long,
    val form: PropForm,
) {
    /** All allowed values, expanding a range form. Empty when the camera gives no list. */
    fun allowedValues(): List<Long> = when (val f = form) {
        is PropForm.Enumeration -> f.values
        is PropForm.Range -> if (f.step <= 0) listOf(f.min, f.max).distinct()
            else generateSequence(f.min) { it + f.step }.takeWhile { it <= f.max }.take(10_000).toList()
        PropForm.None -> emptyList()
    }

    companion object {
        fun parse(data: ByteArray): PropDesc {
            val r = PtpReader(data)
            val code = r.u16()
            val type = r.u16()
            val getSet = r.u8()
            val def = r.value(type)
            val cur = r.value(type)
            val form = if (r.remaining == 0) PropForm.None else when (r.u8()) {
                1 -> PropForm.Range(r.value(type), r.value(type), r.value(type))
                2 -> {
                    val n = r.u16()
                    PropForm.Enumeration(List(n) { r.value(type) })
                }
                else -> PropForm.None
            }
            return PropDesc(code, type, getSet == 1, def, cur, form)
        }
    }
}

data class ObjectInfo(
    val storageId: Long,
    val format: Int,
    val compressedSize: Long,
    val thumbFormat: Int,
    val imageWidth: Long,
    val imageHeight: Long,
    val parent: Long,
    val filename: String,
    /** "YYYYMMDDThhmmss" as the camera reports it; empty if missing. */
    val captureDate: String = "",
) {
    val isJpeg: Boolean get() = format == PtpFormat.EXIF_JPEG || filename.endsWith(".JPG", ignoreCase = true)
    val isRaw: Boolean get() = filename.endsWith(".NEF", ignoreCase = true)

    companion object {
        fun parse(data: ByteArray): ObjectInfo {
            val r = PtpReader(data)
            val storage = r.u32()
            val format = r.u16()
            r.u16() // protection status
            val size = r.u32()
            val thumbFormat = r.u16()
            r.u32() // thumb size
            r.u32(); r.u32() // thumb w, h
            val w = r.u32()
            val h = r.u32()
            r.u32() // bit depth
            val parent = r.u32()
            r.u16() // association type
            r.u32() // association desc
            r.u32() // sequence number
            val name = r.string()
            val date = runCatching { r.string() }.getOrDefault("")
            return ObjectInfo(storage, format, size, thumbFormat, w, h, parent, name, date)
        }
    }
}

data class PtpEvent(val code: Int, val params: List<Long>) {
    override fun toString(): String = "Event(0x%04X, %s)".format(code, params)

    companion object {
        /** Nikon GetEvent (0x90C7) payload: u16 count, then count × (u16 code, u32 param). */
        fun parseNikonEventList(data: ByteArray): List<PtpEvent> {
            if (data.size < 2) return emptyList()
            val r = PtpReader(data)
            val n = r.u16()
            val out = ArrayList<PtpEvent>(n)
            repeat(n) {
                if (r.remaining < 6) return out
                out += PtpEvent(r.u16(), listOf(r.u32()))
            }
            return out
        }
    }
}
