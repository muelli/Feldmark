// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.transport

import io.github.muelli.feldmark.log.Log
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The serial service of the PM5's wireless module: one characteristic for both directions. */
class BleLink private constructor(private val gatt: Gatt) : ProxmarkLink, Gatt.Events {
    private val events = LinkedBlockingQueue<GattEvent>()
    private val received = LinkedBlockingQueue<ByteArray>()
    @Volatile private var ended = false
    private var chunk = DEFAULT_MTU - ATT_HEAD

    override fun on(event: GattEvent) {
        Log.debug(TAG) { "event: $event" }
        if (event is GattEvent.Disconnected) finish()
        events += event
    }

    override fun onNotification(bytes: ByteArray) {
        Log.frame(TAG, "rx", bytes)
        received += bytes
    }

    private fun finish() {
        ended = true
        received += END
    }

    private inline fun <reified T : GattEvent> await(seconds: Long, start: () -> Boolean): T {
        if (!start()) throw IOException("Bluetooth refused the operation")
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
        while (true) {
            val event = events.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
            when {
                event is T -> return event
                event is GattEvent.Disconnected || ended -> throw IOException("Bluetooth disconnected: $event")
                event == null -> throw IOException("no ${T::class.simpleName} within $seconds s")
            }
        }
    }

    private fun setUp() {
        await<GattEvent.Connected>(CONNECT_S) { gatt.connect(this); true }
        val mtu = await<GattEvent.Mtu>(STEP_S) { gatt.requestMtu(MAX_MTU) }
        if (mtu.status == 0) chunk = minOf(mtu.mtu - ATT_HEAD, MAX_VALUE)
        if (!await<GattEvent.Discovered>(STEP_S) { gatt.discover() }.found) {
            throw IOException("This device has no Proxmark service")
        }
        subscribe()
        Log.info(TAG) { "open, $chunk bytes per write, paired: ${gatt.bonded}" }
    }

    /** The first operation that needs pairing, if the Proxmark requires it. Android may ask for the passkey here. */
    private fun subscribe() {
        var status = await<GattEvent.Subscribed>(PAIR_S) { gatt.subscribe() }.status
        if (status in SECURITY && !gatt.bonded) {
            if (!await<GattEvent.Bonded>(PAIR_S) { gatt.bond() }.success) throw PairingException("not paired")
            status = await<GattEvent.Subscribed>(STEP_S) { gatt.subscribe() }.status
        }
        if (status in SECURITY) throw PairingException("the Proxmark refuses this phone, status $status")
        if (status != 0) throw IOException("no notifications, status $status")
    }

    override fun read(): ByteArray? {
        val bytes = received.take()
        if (bytes !== END) return bytes
        // For the next call.
        received += END
        return null
    }

    override fun write(bytes: ByteArray) {
        for (start in bytes.indices step chunk) {
            val part = bytes.copyOfRange(start, minOf(start + chunk, bytes.size))
            Log.frame(TAG, "tx", part)
            val status = await<GattEvent.Written>(STEP_S) { !ended && gatt.write(part) }.status
            if (status != 0) throw IOException("write failed, status $status")
        }
    }

    override fun close() {
        finish()
        gatt.close()
    }

    companion object {
        private const val TAG = "Ble"
        private const val TRIES = 3
        private const val CONNECT_S = 20L
        private const val STEP_S = 10L
        private const val PAIR_S = 90L
        private const val DEFAULT_MTU = 23
        private const val MAX_MTU = 517
        private const val ATT_HEAD = 3
        private const val MAX_VALUE = 512
        private val END = ByteArray(0)

        /** Insufficient authentication, authorisation, encryption; and Android's own "authentication failed". */
        private val SECURITY = setOf(5, 8, 15, 137)

        /** Connects and waits until the link is ready. Android's first attempt often fails for no reason. */
        fun open(newGatt: () -> Gatt): BleLink {
            var tries = 0
            while (true) {
                val link = BleLink(newGatt())
                try {
                    link.setUp()
                    return link
                } catch (e: IOException) {
                    link.close()
                    Log.warn(TAG) { "attempt ${++tries}: $e" }
                    if (e is PairingException || tries == TRIES) throw e
                }
            }
        }
    }
}
