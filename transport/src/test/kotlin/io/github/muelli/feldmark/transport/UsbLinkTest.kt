// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.transport

import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertThrows
import org.junit.Test

private class FakePort : UsbPort {
    val packets = LinkedBlockingQueue<ByteArray>()
    val written = mutableListOf<ByteArray>()
    var takes = true
    var endless = false
    @Volatile var gone = false
    @Volatile var reading = false
    @Volatile var closedWhileReading = false
    @Volatile var closes = 0

    override fun read(timeoutMs: Long): ByteArray? {
        if (endless) return ByteArray(0)
        reading = true
        val packet = packets.poll(timeoutMs, TimeUnit.MILLISECONDS)
        reading = false
        if (packet == null && gone) throw IOException("gone")
        return packet
    }

    override fun write(bytes: ByteArray) = takes.also { if (it) written += bytes }

    override fun close() {
        closedWhileReading = reading
        closes++
    }
}

class UsbLinkTest {
    private val port = FakePort()
    private val link = UsbLink(port)

    @Test
    fun bytesPassInBothDirections() {
        link.write(byteArrayOf(1, 2))
        assertThat(port.written.single()).isEqualTo(byteArrayOf(1, 2))
        port.packets += byteArrayOf(3)
        assertThat(link.read()).isEqualTo(byteArrayOf(3))
    }

    @Test
    fun anEmptyPacketIsNotTheEnd() {
        port.packets += ByteArray(0)
        port.packets += byteArrayOf(4)
        assertThat(link.read()).isEqualTo(byteArrayOf(4))
    }

    @Test
    fun aPortThatSendsOnlyEmptyPacketsEnds() {
        port.endless = true
        assertThat(link.read()).isNull()
    }

    @Test
    fun aPulledCableEndsTheLink() {
        port.packets += byteArrayOf(5)
        port.gone = true
        assertThat(link.read()).isEqualTo(byteArrayOf(5))
        assertThat(link.read()).isNull()
        port.takes = false
        assertThrows(IOException::class.java) { link.write(byteArrayOf(1)) }
    }

    @Test
    fun closingEndsAWaitingReadFirst() {
        var result: ByteArray? = byteArrayOf(0)
        val reader = thread { result = link.read() }
        while (!port.reading) Thread.sleep(1)
        link.close()
        link.close()
        reader.join(5_000)
        assertThat(reader.isAlive).isFalse()
        assertThat(result).isNull()
        assertThat(port.closedWhileReading).isFalse()
        assertThat(port.closes).isEqualTo(1)
        assertThrows(IOException::class.java) { link.write(byteArrayOf(1)) }
    }
}
