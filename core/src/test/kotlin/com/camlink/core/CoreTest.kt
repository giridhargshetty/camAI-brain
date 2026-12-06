package com.camlink.core

import com.camlink.core.analysis.Box
import com.camlink.core.analysis.LumaAnalyzer
import com.camlink.core.analysis.ShotAnalysis
import com.camlink.core.camera.Camera
import com.camlink.core.camera.CameraEvent
import com.camlink.core.camera.CameraState
import com.camlink.core.camera.Setting
import com.camlink.core.exposure.Exposure
import com.camlink.core.ptp.*
import com.camlink.core.rules.Requirements
import com.camlink.core.rules.RuleEngine
import com.camlink.core.rules.ShotExposure
import java.util.ArrayDeque
import kotlin.test.*

/** Simulates a PTP camera at the USB-packet level, so framing bugs show up. */
class FakeCamera(
    private val handler: (code: Int, params: List<Long>, data: ByteArray?) -> Pair<Int, ByteArray?>,
    override val maxPacketSize: Int = 512,
) : BulkPipe {
    private val toHost = ArrayDeque<ByteArray>()
    private var pendingCmd: Triple<Int, Int, List<Long>>? = null
    val received = ArrayList<Pair<Int, ByteArray?>>()

    override fun write(data: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        if (length == 0) return 0
        val c = PtpReader(data.copyOfRange(offset, offset + length))
        c.u32(); val type = c.u16(); val code = c.u16(); val tx = c.u32().toInt()
        val payload = data.copyOfRange(offset + 12, offset + length)
        when (type) {
            ContainerType.COMMAND -> {
                val pr = PtpReader(payload); val ps = ArrayList<Long>(); while (pr.remaining >= 4) ps += pr.u32()
                if (code == PtpOp.SET_DEVICE_PROP_VALUE) pendingCmd = Triple(code, tx, ps) else respond(code, tx, ps, null)
            }
            ContainerType.DATA -> { val p = pendingCmd!!; pendingCmd = null; respond(p.first, p.second, p.third, payload) }
        }
        return length
    }

    private fun respond(code: Int, tx: Int, params: List<Long>, data: ByteArray?) {
        received += code to data
        val (resp, out) = handler(code, params, data)
        if (out != null) {
            val full = Containers.build(ContainerType.DATA, code, tx, out)
            // Split into packet-sized transfers like real hardware, with a ZLP on exact multiples.
            var off = 0
            while (off < full.size) { val n = minOf(4096, full.size - off); toHost += full.copyOfRange(off, off + n); off += n }
            if (full.size % maxPacketSize == 0) toHost += ByteArray(0)
        }
        toHost += Containers.build(ContainerType.RESPONSE, resp, tx, ByteArray(0))
    }

    override fun read(buffer: ByteArray, timeoutMs: Int): Int {
        val p = toHost.poll() ?: return -1
        p.copyInto(buffer); return p.size
    }
}

private fun ptpString(s: String): ByteArray {
    val w = PtpWriter(); if (s.isEmpty()) return w.u8(0).toByteArray()
    w.u8(s.length + 1); s.forEach { w.u16(it.code) }; w.u16(0); return w.toByteArray()
}
private fun u16Arr(v: List<Int>) = PtpWriter().u32(v.size.toLong()).apply { v.forEach { u16(it) } }.toByteArray()

private fun deviceInfo(ops: List<Int>, props: List<Int>) = PtpWriter().u16(100).u32(0x0A).u16(100).bytes(ptpString("microsoft.com: 1.0"))
    .u16(0).bytes(u16Arr(ops)).bytes(u16Arr(listOf(0x4002))).bytes(u16Arr(props)).bytes(u16Arr(emptyList())).bytes(u16Arr(listOf(0x3801)))
    .bytes(ptpString("Nikon Corporation")).bytes(ptpString("D5600")).bytes(ptpString("V1.20")).bytes(ptpString("000008696775")).toByteArray()

private fun enumDesc(code: Int, type: Int, cur: Long, values: List<Long>) =
    PtpWriter().u16(code).u16(type).u8(1).value(type, cur).value(type, cur).u8(2).u16(values.size).apply { values.forEach { value(type, it) } }.toByteArray()

class PtpTest {
    @Test fun `parses device info and property descriptors`() {
        val di = DeviceInfo.parse(deviceInfo(listOf(0x1001, 0x90C7), listOf(0x5007)))
        assertEquals("D5600", di.model)
        assertEquals("Nikon Corporation", di.manufacturer)
        assertTrue(PtpOp.NIKON_GET_EVENT in di.operations)

        val pd = PropDesc.parse(enumDesc(PtpProp.EXPOSURE_BIAS, PtpType.INT16, -333, listOf(-1000, -667, -333, 0, 333)))
        assertEquals(-333, pd.current)
        assertEquals(listOf(-1000L, -667, -333, 0, 333), pd.allowedValues())
    }

    @Test fun `range form expands`() {
        val d = PtpWriter().u16(0x500F).u16(PtpType.UINT16).u8(1).u16(100).u16(200).u8(1).u16(100).u16(400).u16(100).toByteArray()
        assertEquals(listOf(100L, 200, 300, 400), PropDesc.parse(d).allowedValues())
    }

    @Test fun `large object download survives chunking and zero-length packet`() {
        // 12-byte header + 1012 bytes = 1024 = exact multiple of 512 → camera sends a ZLP.
        val payload = ByteArray(1012) { (it % 251).toByte() }
        val pipe = FakeCamera({ code, _, _ ->
            when (code) {
                PtpOp.GET_OBJECT -> PtpResponse.OK to payload
                else -> PtpResponse.OK to null
            }
        })
        val s = PtpSession(PtpTransport(pipe))
        assertContentEquals(payload, s.getObject(1))
        // The next transaction must not be confused by the ZLP.
        assertTrue(s.execute(PtpOp.CLOSE_SESSION).ok)

        val big = ByteArray(5_000_000) { (it * 7).toByte() }
        val pipe2 = FakeCamera({ _, _, _ -> PtpResponse.OK to big })
        assertContentEquals(big, PtpSession(PtpTransport(pipe2)).getObject(2))
    }

    @Test fun `set property sends data phase and retries when busy`() {
        var busy = 2
        val pipe = FakeCamera({ code, _, _ ->
            if (code == PtpOp.SET_DEVICE_PROP_VALUE && busy-- > 0) PtpResponse.DEVICE_BUSY to null else PtpResponse.OK to null
        })
        PtpSession(PtpTransport(pipe), sleeper = {}).setPropValue(PtpProp.EXPOSURE_INDEX, PtpType.UINT16, 800)
        val sets = pipe.received.filter { it.first == PtpOp.SET_DEVICE_PROP_VALUE }
        assertEquals(3, sets.size)
        assertContentEquals(byteArrayOf(0x20, 0x03), sets.last().second) // 800 LE
    }

    @Test fun `camera connects and reports new photos via Nikon GetEvent`() {
        var events = PtpWriter().u16(0).toByteArray() // initial drain: no events
        val pipe = FakeCamera({ code, params, _ ->
            when (code) {
                PtpOp.GET_DEVICE_INFO -> PtpResponse.OK to deviceInfo(listOf(0x1001, 0x1002, 0x90C7), listOf(0x5007, 0x500F))
                PtpOp.NIKON_GET_EVENT -> (PtpResponse.OK to events).also {
                    events = PtpWriter().u16(2).u16(0x4002).u32(0xFFFF0001).u16(0x4006).u32(0x5007).toByteArray()
                }
                PtpOp.GET_DEVICE_PROP_DESC -> PtpResponse.OK to when (params[0].toInt()) {
                    PtpProp.F_NUMBER -> enumDesc(PtpProp.F_NUMBER, PtpType.UINT16, 560, listOf(560, 630, 710, 800))
                    PtpProp.EXPOSURE_INDEX -> enumDesc(PtpProp.EXPOSURE_INDEX, PtpType.UINT16, 100, listOf(100, 200, 400))
                    PtpProp.EXPOSURE_PROGRAM_MODE -> enumDesc(PtpProp.EXPOSURE_PROGRAM_MODE, PtpType.UINT16, 3, listOf(1, 2, 3, 4))
                    else -> return@FakeCamera PtpResponse.OPERATION_NOT_SUPPORTED to null
                }
                else -> PtpResponse.OK to null
            }
        })
        val cam = Camera(PtpSession(PtpTransport(pipe)))
        assertEquals("D5600", cam.connect().model)
        val st = cam.readState()
        assertEquals("A", st.modeName)
        assertEquals(560, st.fNumber!!.raw)
        assertNull(st.shutter) // not in the supported-properties list
        assertEquals(listOf(CameraEvent.NewObject(0xFFFF0001), CameraEvent.SettingsChanged), cam.pollEvents())
    }
}

class EngineTest {
    private fun setting(code: Int, type: Int, cur: Long, allowed: List<Long>) =
        Setting(PropDesc(code, type, true, cur, cur, PropForm.Enumeration(allowed)), allowed)

    private val shutters = Exposure.THIRD_STOP_SHUTTERS.map(Exposure::shutterRaw)
    private val isos = listOf(100L, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400, 25600)
    private val evs = (-15..15).map { (it * 1000 / 3).toLong() }

    private fun state(mode: Long, shutterSec: Double, iso: Long, ev: Long = 0) = CameraState(
        "D5600", mode,
        setting(PtpProp.F_NUMBER, PtpType.UINT16, 560, listOf(560)),
        setting(PtpProp.EXPOSURE_TIME, PtpType.UINT32, Exposure.shutterRaw(shutterSec), shutters),
        setting(PtpProp.EXPOSURE_INDEX, PtpType.UINT16, iso, isos),
        setting(PtpProp.EXPOSURE_BIAS, PtpType.INT16, ev, evs), battery = 3,
    )

    private fun analysis(face: Double?, center: Double = 0.46, clipped: Double = 0.0) =
        ShotAnalysis(100, 100, face?.let { Box(40, 30, 60, 55) }, face, center, center, clipped, 0.0)

    @Test fun `dark face in M mode lowers shutter until min then raises ISO`() {
        // Face at 0.27 vs target 0.55 ≈ +2 EV (linear 0.06 → 0.26).
        val st = state(1, 1.0 / 250, 100)
        val d = RuleEngine.decide(analysis(0.27), ShotExposure(1.0 / 250, 5.6, 100), st, Requirements())
        assertEquals(2.0, d.correctionStops, 0.01)
        val shutter = d.changes.single { it.setting.code == PtpProp.EXPOSURE_TIME }
        val iso = d.changes.single { it.setting.code == PtpProp.EXPOSURE_INDEX }
        // +2 EV from 1/250 @ 100: 1/125 is the floor, so ISO takes the other stop: 1/125 @ 200.
        assertEquals("1/125", Exposure.formatShutterRaw(shutter.newRaw))
        assertEquals(200, iso.newRaw)
    }

    @Test fun `bright scene in M mode drops ISO before speeding shutter`() {
        val st = state(1, 1.0 / 125, 800)
        val d = RuleEngine.decide(analysis(null, center = 0.8), ShotExposure(1.0 / 125, 5.6, 800), st, Requirements(protectHighlights = false))
        assertTrue(d.correctionStops < 0)
        val isoChange = d.changes.single { it.setting.code == PtpProp.EXPOSURE_INDEX }
        assertTrue(isoChange.newRaw < 800)
        assertTrue(d.changes.none { it.setting.code == PtpProp.EXPOSURE_TIME && Exposure.shutterSeconds(it.newRaw)!! > 1.0 / 125 })
    }

    @Test fun `on-target face changes nothing`() {
        val d = RuleEngine.decide(analysis(0.56), ShotExposure(1.0 / 125, 5.6, 200), state(1, 1.0 / 125, 200), Requirements())
        assertEquals(0.0, d.correctionStops)
        assertTrue(d.changes.isEmpty())
    }

    @Test fun `aperture priority uses exposure compensation and warns about slow shutter`() {
        val d = RuleEngine.decide(analysis(0.35), ShotExposure(1.0 / 30, 5.6, 3200), state(3, 1.0 / 30, 3200, ev = 333), Requirements())
        val c = d.changes.single()
        assertEquals(PtpProp.EXPOSURE_BIAS, c.setting.code)
        assertTrue(c.newRaw > 333)
        assertTrue(d.notes.any { "slower than your 1/125" in it })
    }

    @Test fun `blown highlights stop brightening`() {
        val d = RuleEngine.decide(analysis(0.35, clipped = 0.05), ShotExposure(1.0 / 125, 5.6, 200), state(1, 1.0 / 125, 200), Requirements())
        assertEquals(0.0, d.correctionStops)
    }

    @Test fun `not enough light is reported`() {
        val d = RuleEngine.decide(analysis(0.1), ShotExposure(1.0 / 125, 5.6, 3200), state(1, 1.0 / 125, 3200), Requirements())
        assertTrue(d.notes.any { it.startsWith("Not enough light") })
    }

    @Test fun `luma analyzer measures face and clipping`() {
        val w = 10; val h = 10
        val luma = ByteArray(w * h) { 100 }
        for (y in 2 until 4) for (x in 2 until 4) luma[y * w + x] = 200.toByte()
        luma[99] = 255.toByte()
        val a = LumaAnalyzer.analyze(luma, w, h, Box(2, 2, 4, 4))
        assertEquals(200 / 255.0, a.faceMeanLuma!!, 1e-9)
        assertEquals(0.01, a.clippedFraction, 1e-9)
    }
}
