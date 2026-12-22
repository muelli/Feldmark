// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.transport

import io.github.muelli.feldmark.log.Log
import java.io.Closeable
import java.io.IOException

/** The few USB operations that [UsbLink] needs, on an open serial interface. */
interface UsbPort : Closeable {
    /** The next packet, which may be empty. Null if there is none within [timeoutMs]. */
    @Throws(IOException::class)
    fun read(timeoutMs: Long): ByteArray?

    /** False if the Proxmark did not take all [bytes]. */
    fun write(bytes: ByteArray): Boolean
}

/** A Proxmark on the USB port. */
class UsbLink(private val port: UsbPort) : ProxmarkLink {
    /** Held during each use of [port] by the reader, so that nothing closes it meanwhile. */
    private val lock = Any()
    @Volatile private var closed = false

    override fun read(): ByteArray? {
        var empty = 0
        while (!closed) {
            val packet = try {
                synchronized(lock) { if (closed) return null else port.read(WAIT_MS) }
            } catch (e: IOException) {
                Log.debug(TAG) { "the port has gone: $e" }
                return null
            }
            when {
                packet == null -> empty = 0
                packet.isNotEmpty() -> {
                    Log.frame(TAG, "rx", packet)
                    return packet
                }
                // One empty packet ends a transfer. An endless row of them is a broken port.
                ++empty > MAX_EMPTY -> {
                    Log.warn(TAG) { "only empty packets" }
                    return null
                }
            }
        }
        return null
    }

    override fun write(bytes: ByteArray) {
        Log.frame(TAG, "tx", bytes)
        if (closed || !port.write(bytes)) throw IOException("USB write failed")
    }

    /** Not during a [write]: both belong to the same thread. */
    override fun close() {
        if (closed) return
        closed = true
        synchronized(lock) { port.close() }
        Log.debug(TAG) { "closed" }
    }

    private companion object {
        const val TAG = "Usb"
        const val WAIT_MS = 200L
        const val MAX_EMPTY = 100
    }
}
