package com.camlink.core.ptp

import java.io.ByteArrayOutputStream

/** Little-endian reader for PTP datasets. */
class PtpReader(private val b: ByteArray, var pos: Int = 0) {
    val remaining: Int get() = b.size - pos

    private fun need(n: Int) {
        if (pos + n > b.size) throw PtpException("Truncated PTP data: need $n bytes at $pos, have ${b.size}")
    }

    fun u8(): Int { need(1); return b[pos++].toInt() and 0xFF }
    fun i8(): Int { need(1); return b[pos++].toInt() }
    fun u16(): Int { need(2); val v = (b[pos].toInt() and 0xFF) or ((b[pos + 1].toInt() and 0xFF) shl 8); pos += 2; return v }
    fun i16(): Int = u16().toShort().toInt()
    fun u32(): Long {
        need(4)
        var v = 0L
        for (i in 0 until 4) v = v or ((b[pos + i].toLong() and 0xFF) shl (8 * i))
        pos += 4
        return v
    }
    fun i32(): Int = u32().toInt()
    fun u64(): Long {
        need(8)
        var v = 0L
        for (i in 0 until 8) v = v or ((b[pos + i].toLong() and 0xFF) shl (8 * i))
        pos += 8
        return v
    }

    /** PTP string: u8 char count (including NUL), then UTF-16LE. */
    fun string(): String {
        val n = u8()
        if (n == 0) return ""
        val sb = StringBuilder()
        for (i in 0 until n) {
            val c = u16()
            if (c != 0) sb.append(c.toChar())
        }
        return sb.toString()
    }

    fun u32Array(): List<Long> {
        val n = u32().toInt()
        return List(n) { u32() }
    }

    fun u16Array(): List<Int> {
        val n = u32().toInt()
        return List(n) { u16() }
    }

    /** Reads one value of a PTP integer type, widened to Long (signed types sign-extended). */
    fun value(type: Int): Long = when (type) {
        PtpType.INT8 -> i8().toLong()
        PtpType.UINT8 -> u8().toLong()
        PtpType.INT16 -> i16().toLong()
        PtpType.UINT16 -> u16().toLong()
        PtpType.INT32 -> i32().toLong()
        PtpType.UINT32 -> u32()
        PtpType.INT64, PtpType.UINT64 -> u64()
        PtpType.STR -> { string(); 0L }
        else -> throw PtpException("Unsupported PTP data type 0x%04X".format(type))
    }
}

/** Little-endian writer for PTP containers and values. */
class PtpWriter {
    private val out = ByteArrayOutputStream()

    fun u8(v: Int) = apply { out.write(v and 0xFF) }
    fun u16(v: Int) = apply { out.write(v and 0xFF); out.write((v shr 8) and 0xFF) }
    fun u32(v: Long) = apply { for (i in 0 until 4) out.write(((v shr (8 * i)) and 0xFF).toInt()) }
    fun u64(v: Long) = apply { for (i in 0 until 8) out.write(((v shr (8 * i)) and 0xFF).toInt()) }
    fun bytes(b: ByteArray) = apply { out.write(b) }

    fun value(type: Int, v: Long) = apply {
        when (type) {
            PtpType.INT8, PtpType.UINT8 -> u8(v.toInt())
            PtpType.INT16, PtpType.UINT16 -> u16(v.toInt())
            PtpType.INT32, PtpType.UINT32 -> u32(v)
            PtpType.INT64, PtpType.UINT64 -> u64(v)
            else -> throw PtpException("Cannot encode PTP data type 0x%04X".format(type))
        }
    }

    fun toByteArray(): ByteArray = out.toByteArray()
}

object Containers {
    const val HEADER_SIZE = 12

    fun build(type: Int, code: Int, txId: Int, payload: ByteArray): ByteArray =
        PtpWriter()
            .u32((HEADER_SIZE + payload.size).toLong())
            .u16(type)
            .u16(code)
            .u32(txId.toLong() and 0xFFFFFFFFL)
            .bytes(payload)
            .toByteArray()

    fun command(code: Int, txId: Int, params: IntArray): ByteArray {
        require(params.size <= 5) { "PTP allows at most 5 parameters" }
        val w = PtpWriter()
        params.forEach { w.u32(it.toLong() and 0xFFFFFFFFL) }
        return build(ContainerType.COMMAND, code, txId, w.toByteArray())
    }
}
