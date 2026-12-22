// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.transport

import com.google.common.truth.Truth.assertThat
import java.io.IOException
import org.junit.Assert.assertThrows
import org.junit.Test

/** Answers every operation at once. */
private class FakeGatt(
    private val mtu: GattEvent.Mtu = GattEvent.Mtu(100, 0),
    private val service: Boolean = true,
    private val subscribed: MutableList<Int> = mutableListOf(0),
    private val pairs: Boolean = true,
    private val connects: Boolean = true,
    override var bonded: Boolean = false,
) : Gatt {
    lateinit var events: Gatt.Events
    val written = mutableListOf<ByteArray>()
    var bondRequests = 0
    var closed = false

    private fun answer(event: GattEvent) = true.also { events.on(event) }

    override fun connect(events: Gatt.Events) {
        this.events = events
        answer(if (connects) GattEvent.Connected else GattEvent.Disconnected(133))
    }

    override fun requestMtu(mtu: Int) = answer(this.mtu)
    override fun discover() = answer(GattEvent.Discovered(service))
    override fun subscribe() = answer(GattEvent.Subscribed(subscribed.removeFirst()))
    override fun write(bytes: ByteArray) = answer(GattEvent.Written(0)).also { written += bytes }
    override fun bond(): Boolean {
        bondRequests++
        bonded = pairs
        return answer(GattEvent.Bonded(pairs))
    }

    override fun close() { closed = true }
}

class BleLinkTest {
    @Test
    fun bytesPassInBothDirectionsAndWritesFitTheMtu() {
        val gatt = FakeGatt()
        val link = BleLink.open { gatt }
        link.write(ByteArray(250))
        assertThat(gatt.written.map { it.size }).containsExactly(97, 97, 56).inOrder()
        gatt.events.onNotification(byteArrayOf(1))
        gatt.events.onNotification(byteArrayOf(2))
        assertThat(link.read()).isEqualTo(byteArrayOf(1))
        assertThat(link.read()).isEqualTo(byteArrayOf(2))
    }

    @Test
    fun aWriteNeverExceedsTheLongestAttribute() {
        val gatt = FakeGatt(mtu = GattEvent.Mtu(517, 0))
        BleLink.open { gatt }.write(ByteArray(600))
        assertThat(gatt.written.map { it.size }).containsExactly(512, 88).inOrder()
    }

    @Test
    fun withoutALargerMtuItUsesTheSmallest() {
        val gatt = FakeGatt(mtu = GattEvent.Mtu(517, 1))
        BleLink.open { gatt }.write(ByteArray(21))
        assertThat(gatt.written.map { it.size }).containsExactly(20, 1).inOrder()
    }

    @Test
    fun theFirstAttemptsMayFail() {
        val gatts = mutableListOf(FakeGatt(connects = false), FakeGatt(connects = false), FakeGatt())
        val used = gatts.toList()
        BleLink.open { gatts.removeFirst() }
        assertThat(used.map { it.closed }).containsExactly(true, true, false).inOrder()
        assertThrows(IOException::class.java) { BleLink.open { FakeGatt(connects = false) } }
    }

    @Test
    fun aProxmarkThatRequiresPairingIsPaired() {
        val gatt = FakeGatt(subscribed = mutableListOf(5, 0))
        BleLink.open { gatt }
        assertThat(gatt.bondRequests).isEqualTo(1)
    }

    @Test
    fun aWrongPasskeyEndsTheAttempt() {
        val gatts = mutableListOf(FakeGatt(subscribed = mutableListOf(15), pairs = false))
        assertThrows(PairingException::class.java) { BleLink.open { gatts.removeFirst() } }
    }

    @Test
    fun aProxmarkThatForgotThisPhoneIsReported() {
        val gatt = FakeGatt(subscribed = mutableListOf(5), bonded = true)
        assertThrows(PairingException::class.java) { BleLink.open { gatt } }
        assertThat(gatt.bondRequests).isEqualTo(0)
    }

    @Test
    fun anotherDeviceIsRefused() {
        assertThrows(IOException::class.java) { BleLink.open { FakeGatt(service = false) } }
    }

    @Test
    fun aLostConnectionEndsReadAndWrite() {
        val gatt = FakeGatt()
        val link = BleLink.open { gatt }
        gatt.events.onNotification(byteArrayOf(1))
        gatt.events.on(GattEvent.Disconnected(8))
        assertThat(link.read()).isEqualTo(byteArrayOf(1))
        assertThat(link.read()).isNull()
        assertThat(link.read()).isNull()
        assertThrows(IOException::class.java) { link.write(byteArrayOf(1)) }
    }
}
