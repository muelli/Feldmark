// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.transport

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
import android.hardware.usb.UsbRequest
import android.os.Build
import io.github.muelli.feldmark.log.Log
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.TimeoutException

private const val TAG = "Usb"

/** The Proxmark on the phone's USB port. */
class UsbProxmark(private val context: Context) {
    private val manager: UsbManager? = context.getSystemService(UsbManager::class.java)

    private val device: UsbDevice?
        get() = manager?.deviceList?.values?.firstOrNull { it.vendorId == VENDOR && it.productId == PRODUCT }

    val attached: Boolean get() = device != null

    /** Calls [onChange] now, and each time a Proxmark is plugged in or out, until the result is closed. */
    fun watch(onChange: (attached: Boolean) -> Unit): Closeable {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                Log.debug(TAG) { "${intent.action?.substringAfterLast('.')}, attached: $attached" }
                onChange(attached)
            }
        }
        val changes = IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED)
        changes.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        context.registerReceiver(receiver, changes)
        onChange(attached)
        return Closeable { context.unregisterReceiver(receiver) }
    }

    /** Android asks the user, unless they have agreed already. The answer counts for all processes of the app. */
    fun askForPermission(onAnswer: (granted: Boolean) -> Unit) {
        val device = device ?: return onAnswer(false)
        val manager = manager ?: return onAnswer(false)
        if (manager.hasPermission(device)) return onAnswer(true)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                context.unregisterReceiver(this)
                val granted = manager.hasPermission(device)
                Log.debug(TAG) { "permission: $granted" }
                onAnswer(granted)
            }
        }
        val filter = IntentFilter(PERMISSION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag") // The flag does not exist yet.
            context.registerReceiver(receiver, filter)
        }
        val answer = Intent(PERMISSION).setPackage(context.packageName)
        manager.requestPermission(device, PendingIntent.getBroadcast(context, 0, answer, PendingIntent.FLAG_IMMUTABLE))
    }

    @Throws(IOException::class)
    fun open(): UsbLink {
        val manager = manager ?: throw IOException("no USB host")
        val device = device ?: throw IOException("no Proxmark on the USB port")
        // A missing permission is a SecurityException.
        val connection = manager.openDevice(device) ?: throw IOException("Android cannot open the device")
        try {
            return UsbLink(AndroidUsbPort(device, connection))
        } catch (e: IOException) {
            connection.close()
            throw e
        }
    }

    private companion object {
        const val PERMISSION = "io.github.muelli.feldmark.USB_PERMISSION"

        // Also in res/xml/usb_proxmark.xml.
        const val VENDOR = 0x9ac4
        const val PRODUCT = 0x4b8f
    }
}

/** A standard serial interface: CDC-ACM. */
private class AndroidUsbPort(device: UsbDevice, private val connection: UsbDeviceConnection) : UsbPort {
    private val output: UsbEndpoint
    private val requests: List<UsbRequest>

    init {
        val interfaces = (0 until device.interfaceCount).map(device::getInterface)
        val control = interfaces.firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_COMM }
        val data = interfaces.firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA }
        val input = data?.bulk(UsbConstants.USB_DIR_IN)
        val output = data?.bulk(UsbConstants.USB_DIR_OUT)
        if (control == null || input == null || output == null) throw IOException("no serial interface")
        this.output = output
        // By force: some phones have a driver of their own for such devices.
        for (part in listOf(control, data)) {
            if (!connection.claimInterface(part, true)) throw IOException("interface ${part.id} is in use")
        }
        // As a computer does it. The Proxmark ignores the speed.
        setUp("line coding", SET_LINE_CODING, 0, control.id, LINE_CODING)
        setUp("line state", SET_CONTROL_LINE_STATE, DTR_RTS, control.id, ByteArray(0))
        // One packet each, so none waits for more data. Several, so the Proxmark can go on sending.
        requests = List(REQUESTS) {
            val request = UsbRequest()
            if (!request.initialize(connection, input)) throw IOException("no USB request")
            request.clientData = ByteBuffer.allocateDirect(input.maxPacketSize)
            request
        }
        requests.forEach(::queue)
        Log.info(TAG) { "open, packets of ${input.maxPacketSize} bytes" }
    }

    private fun UsbInterface.bulk(direction: Int) = (0 until endpointCount).map(::getEndpoint)
        .firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == direction }

    private fun setUp(what: String, request: Int, value: Int, index: Int, data: ByteArray) {
        val result = connection.controlTransfer(TO_INTERFACE, request, value, index, data, data.size, CONTROL_MS)
        Log.debug(TAG) { "set $what: $result" }
    }

    private fun queue(request: UsbRequest) {
        val buffer = request.clientData as ByteBuffer
        buffer.clear()
        if (!request.queue(buffer)) throw IOException("the device is gone")
    }

    override fun read(timeoutMs: Long): ByteArray? {
        val request = try {
            connection.requestWait(timeoutMs) ?: throw IOException("the device is gone")
        } catch (_: TimeoutException) {
            return null
        }
        val buffer = request.clientData as ByteBuffer
        buffer.flip()
        val packet = ByteArray(buffer.remaining()).also(buffer::get)
        try {
            queue(request)
        } catch (e: IOException) {
            // The next call reports it. These bytes still count.
            if (packet.isEmpty()) throw e
        }
        return packet
    }

    override fun write(bytes: ByteArray): Boolean {
        for (start in bytes.indices step MAX_WRITE) {
            val size = minOf(MAX_WRITE, bytes.size - start)
            val sent = connection.bulkTransfer(output, bytes, start, size, WRITE_MS)
            if (sent != size) {
                Log.warn(TAG) { "sent $sent of $size bytes" }
                return false
            }
        }
        return true
    }

    override fun close() {
        // Ends the pending requests.
        connection.close()
        requests.forEach(UsbRequest::close)
    }

    private companion object {
        const val REQUESTS = 16
        const val MAX_WRITE = 16384
        const val WRITE_MS = 10_000
        const val CONTROL_MS = 1_000
        const val TO_INTERFACE = 0x21 // class request
        const val SET_LINE_CODING = 0x20
        const val SET_CONTROL_LINE_STATE = 0x22
        const val DTR_RTS = 3

        /** 115200 baud, 1 stop bit, no parity, 8 bits. */
        val LINE_CODING = byteArrayOf(0x00, 0xC2.toByte(), 0x01, 0x00, 0, 0, 8)
    }
}
