package com.camlink.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.camlink.core.ptp.BulkPipe
import com.camlink.core.ptp.PtpException
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.Closeable
import kotlin.coroutines.resume

/** The camera's PTP interface, opened over USB host mode (USB-OTG cable). */
class AndroidBulkPipe(
    private val connection: UsbDeviceConnection,
    private val intf: UsbInterface,
    private val bulkIn: UsbEndpoint,
    private val bulkOut: UsbEndpoint,
    private val interruptIn: UsbEndpoint?,
) : BulkPipe, Closeable {
    override val maxPacketSize: Int = bulkOut.maxPacketSize

    override fun write(data: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int =
        connection.bulkTransfer(bulkOut, data, offset, length, timeoutMs)

    override fun read(buffer: ByteArray, timeoutMs: Int): Int =
        connection.bulkTransfer(bulkIn, buffer, buffer.size, timeoutMs)

    override fun readInterrupt(buffer: ByteArray, timeoutMs: Int): Int =
        interruptIn?.let { connection.bulkTransfer(it, buffer, buffer.size, timeoutMs) } ?: -1

    override fun close() {
        runCatching { connection.releaseInterface(intf) }
        connection.close()
    }
}

class UsbCameraConnector(private val context: Context) {
    private val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager

    fun findCamera(): UsbDevice? = manager.deviceList.values.firstOrNull { ptpInterface(it) != null }

    fun hasPermission(device: UsbDevice) = manager.hasPermission(device)

    suspend fun requestPermission(device: UsbDevice): Boolean {
        if (manager.hasPermission(device)) return true
        val action = "${context.packageName}.USB_PERMISSION"
        return suspendCancellableCoroutine { cont ->
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    if (intent.action != action) return
                    runCatching { context.unregisterReceiver(this) }
                    if (cont.isActive) cont.resume(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
                }
            }
            ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
            cont.invokeOnCancellation { runCatching { context.unregisterReceiver(receiver) } }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pi = PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName), flags)
            manager.requestPermission(device, pi)
        }
    }

    fun open(device: UsbDevice): AndroidBulkPipe {
        val intf = ptpInterface(device) ?: throw PtpException("${device.productName ?: "Device"} is not a PTP camera")
        var bulkIn: UsbEndpoint? = null
        var bulkOut: UsbEndpoint? = null
        var intr: UsbEndpoint? = null
        for (i in 0 until intf.endpointCount) {
            val ep = intf.getEndpoint(i)
            when {
                ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.direction == UsbConstants.USB_DIR_IN -> bulkIn = ep
                ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.direction == UsbConstants.USB_DIR_OUT -> bulkOut = ep
                ep.type == UsbConstants.USB_ENDPOINT_XFER_INT && ep.direction == UsbConstants.USB_DIR_IN -> intr = ep
            }
        }
        if (bulkIn == null || bulkOut == null) throw PtpException("Camera has no bulk endpoints")
        val conn = manager.openDevice(device) ?: throw PtpException("Could not open the USB device (permission?)")
        if (!conn.claimInterface(intf, true)) {
            conn.close()
            throw PtpException("Another app is using the camera. Close Nikon/photo-import apps and retry")
        }
        return AndroidBulkPipe(conn, intf, bulkIn, bulkOut, intr)
    }

    private fun ptpInterface(d: UsbDevice): UsbInterface? =
        (0 until d.interfaceCount).map { d.getInterface(it) }.firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE }
}
