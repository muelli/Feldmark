// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.transport

/** The few Bluetooth operations that [BleLink] needs. Each one answers with an event. */
interface Gatt {
    val bonded: Boolean

    fun connect(events: Events)
    fun requestMtu(mtu: Int): Boolean
    fun discover(): Boolean
    fun subscribe(): Boolean
    fun write(bytes: ByteArray): Boolean
    fun bond(): Boolean
    fun close()

    interface Events {
        fun on(event: GattEvent)
        fun onNotification(bytes: ByteArray)
    }
}

/** [status][Subscribed.status] is Android's GATT status; 0 is success. */
sealed interface GattEvent {
    data object Connected : GattEvent
    data class Disconnected(val status: Int) : GattEvent
    data class Mtu(val mtu: Int, val status: Int) : GattEvent
    data class Discovered(val found: Boolean) : GattEvent
    data class Subscribed(val status: Int) : GattEvent
    data class Written(val status: Int) : GattEvent
    data class Bonded(val success: Boolean) : GattEvent
}
