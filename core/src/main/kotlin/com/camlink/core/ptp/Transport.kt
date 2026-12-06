package com.camlink.core.ptp

import java.io.ByteArrayOutputStream

/**
 * The raw USB endpoints of a PTP camera. Android implements this with UsbDeviceConnection;
 * tests implement it with a fake. All methods block.
 */
interface BulkPipe {
    /** Max packet size of the bulk-out endpoint (512 for USB 2.0 high speed). */
    val maxPacketSize: Int

    /** Writes bytes to the bulk-out endpoint. Returns bytes written, or negative on error. */
    fun write(data: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int

    /** Reads one transfer from the bulk-in endpoint into [buffer]. Returns bytes read (0 = zero-length packet), negative on error/timeout. */
    fun read(buffer: ByteArray, timeoutMs: Int): Int

    /** Reads one transfer from the interrupt endpoint. Negative on timeout or when there is no interrupt endpoint. */
    fun readInterrupt(buffer: ByteArray, timeoutMs: Int): Int = -1
}

data class PtpResult(val code: Int, val params: List<Long>, val data: ByteArray) {
    val ok: Boolean get() = code == PtpResponse.OK
}

/** PTP-over-USB framing: command, optional data phase, response. Not thread-safe; [PtpSession] serialises calls. */
class PtpTransport(private val pipe: BulkPipe) {
    private val chunk = 16 * 1024 // Older Android versions cap a bulk transfer at 16 KiB.
    private val readBuf = ByteArray(chunk)

    fun transaction(
        code: Int,
        txId: Int,
        params: IntArray,
        dataOut: ByteArray?,
        timeoutMs: Int,
    ): PtpResult {
        writeAll(Containers.command(code, txId, params), timeoutMs)
        if (dataOut != null) writeAll(Containers.build(ContainerType.DATA, code, txId, dataOut), timeoutMs)

        var data = ByteArray(0)
        while (true) {
            val c = readContainer(timeoutMs)
            when (c.type) {
                ContainerType.DATA -> data = c.payload
                ContainerType.RESPONSE -> {
                    val r = PtpReader(c.payload)
                    val ps = ArrayList<Long>()
                    while (r.remaining >= 4) ps += r.u32()
                    return PtpResult(c.code, ps, data)
                }
                else -> throw PtpException("Unexpected container type ${c.type} during transaction 0x%04X".format(code))
            }
        }
    }

    /** Polls the interrupt endpoint for one event. Null on timeout. */
    fun readEvent(timeoutMs: Int): PtpEvent? {
        val buf = ByteArray(64)
        val n = pipe.readInterrupt(buf, timeoutMs)
        if (n < Containers.HEADER_SIZE) return null
        val r = PtpReader(buf.copyOf(n))
        val len = r.u32().toInt()
        val type = r.u16()
        val code = r.u16()
        r.u32() // transaction id
        if (type != ContainerType.EVENT) return null
        val ps = ArrayList<Long>()
        while (r.pos + 4 <= minOf(len, n)) ps += r.u32()
        return PtpEvent(code, ps)
    }

    private fun writeAll(bytes: ByteArray, timeoutMs: Int) {
        var off = 0
        while (off < bytes.size) {
            val len = minOf(chunk, bytes.size - off)
            val n = pipe.write(bytes, off, len, timeoutMs)
            if (n <= 0) throw PtpException("USB write failed ($n)")
            off += n
        }
        // A transfer that is an exact multiple of the packet size must end with a zero-length packet.
        if (bytes.size % pipe.maxPacketSize == 0) pipe.write(bytes, 0, 0, timeoutMs)
    }

    private class Container(val type: Int, val code: Int, val payload: ByteArray)

    private fun readContainer(timeoutMs: Int): Container {
        // Skip zero-length packets left over from a previous data phase.
        var n: Int
        var zlps = 0
        while (true) {
            n = pipe.read(readBuf, timeoutMs)
            if (n < 0) throw PtpException("USB read failed or timed out ($n)")
            if (n > 0) break
            if (++zlps > 4) throw PtpException("Camera sent only empty packets")
        }
        if (n < Containers.HEADER_SIZE) throw PtpException("Short PTP container ($n bytes)")
        val h = PtpReader(readBuf)
        val total = h.u32()
        val type = h.u16()
        val code = h.u16()
        h.u32() // transaction id
        if (total < Containers.HEADER_SIZE || total > Int.MAX_VALUE) throw PtpException("Bad container length $total")

        val payloadLen = total.toInt() - Containers.HEADER_SIZE
        val out = ByteArrayOutputStream(payloadLen)
        out.write(readBuf, Containers.HEADER_SIZE, minOf(n, total.toInt()) - Containers.HEADER_SIZE)
        while (out.size() < payloadLen) {
            val m = pipe.read(readBuf, timeoutMs)
            if (m < 0) throw PtpException("USB read failed mid-transfer ($m) at ${out.size()}/$payloadLen")
            if (m == 0) continue
            out.write(readBuf, 0, minOf(m, payloadLen - out.size()))
        }
        return Container(type, code, out.toByteArray())
    }
}
