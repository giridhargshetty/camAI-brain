package com.camlink.core.ptp

/**
 * One PTP session. PTP allows only one transaction at a time, so every call is synchronized.
 */
class PtpSession(
    private val transport: PtpTransport,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
) {
    private var txId = 0
    var isOpen = false
        private set

    @Synchronized
    fun execute(code: Int, vararg params: Int, dataOut: ByteArray? = null, timeoutMs: Int = 5_000): PtpResult {
        val id = if (code == PtpOp.GET_DEVICE_INFO || code == PtpOp.OPEN_SESSION) 0 else ++txId
        return transport.transaction(code, id, params, dataOut, timeoutMs)
    }

    /** Executes and throws unless OK. Retries while the camera reports DeviceBusy. */
    fun require(code: Int, vararg params: Int, dataOut: ByteArray? = null, timeoutMs: Int = 5_000, busyRetries: Int = 30): PtpResult {
        var attempt = 0
        while (true) {
            val r = execute(code, *params, dataOut = dataOut, timeoutMs = timeoutMs)
            if (r.ok) return r
            if (r.code == PtpResponse.DEVICE_BUSY && attempt++ < busyRetries) {
                sleeper(100)
                continue
            }
            throw PtpException("Operation 0x%04X failed: %s".format(code, PtpResponse.name(r.code)), r.code)
        }
    }

    fun getDeviceInfo(): DeviceInfo = DeviceInfo.parse(require(PtpOp.GET_DEVICE_INFO).data)

    fun open() {
        txId = 0
        val r = execute(PtpOp.OPEN_SESSION, 1)
        when (r.code) {
            PtpResponse.OK -> {}
            PtpResponse.SESSION_ALREADY_OPEN -> {
                // Left open by a previous app run: close and reopen so transaction ids start clean.
                execute(PtpOp.CLOSE_SESSION)
                txId = 0
                require(PtpOp.OPEN_SESSION, 1)
            }
            else -> throw PtpException("OpenSession failed: ${PtpResponse.name(r.code)}", r.code)
        }
        isOpen = true
    }

    fun close() {
        if (!isOpen) return
        runCatching { execute(PtpOp.CLOSE_SESSION, timeoutMs = 1_000) }
        isOpen = false
    }

    fun getPropDesc(prop: Int): PropDesc = PropDesc.parse(require(PtpOp.GET_DEVICE_PROP_DESC, prop).data)

    fun setPropValue(prop: Int, dataType: Int, value: Long) {
        require(PtpOp.SET_DEVICE_PROP_VALUE, prop, dataOut = PtpWriter().value(dataType, value).toByteArray())
    }

    fun getStorageIds(): List<Long> = PtpReader(require(PtpOp.GET_STORAGE_IDS).data).u32Array()

    /** Every object on [storageId] (all formats, all folders). */
    fun getObjectHandles(storageId: Long): List<Long> =
        PtpReader(require(PtpOp.GET_OBJECT_HANDLES, storageId.toInt(), 0, 0, timeoutMs = 30_000).data).u32Array()

    fun getObjectInfo(handle: Long): ObjectInfo = ObjectInfo.parse(require(PtpOp.GET_OBJECT_INFO, handle.toInt()).data)

    fun getObject(handle: Long): ByteArray = require(PtpOp.GET_OBJECT, handle.toInt(), timeoutMs = 30_000).data

    fun getThumb(handle: Long): ByteArray = require(PtpOp.GET_THUMB, handle.toInt()).data

    fun nikonGetLargeThumb(handle: Long): ByteArray = require(PtpOp.NIKON_GET_LARGE_THUMB, handle.toInt(), timeoutMs = 10_000).data

    fun nikonGetEvents(): List<PtpEvent> = PtpEvent.parseNikonEventList(require(PtpOp.NIKON_GET_EVENT).data)

    fun initiateCapture() {
        require(PtpOp.INITIATE_CAPTURE, 0, 0, timeoutMs = 10_000)
    }

    /** The interrupt endpoint is independent of the bulk pipe, so this does not take the session lock. */
    fun readInterruptEvent(timeoutMs: Int): PtpEvent? = transport.readEvent(timeoutMs)
}
