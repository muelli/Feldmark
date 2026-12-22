// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.net.LocalSocket
import android.net.LocalSocketAddress
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.pm3.Pm3Client
import io.github.muelli.feldmark.replay.Recording
import io.github.muelli.feldmark.replay.ReplayServer
import io.github.muelli.feldmark.transport.ProxmarkLink
import io.github.muelli.feldmark.transport.SocketBridge
import java.io.File
import java.io.IOException
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test

/** The real client on the local socket, with a link that behaves like BLE: small pieces, with pauses. */
class BridgeTest {
    private val proxmark = ReplayServer(Recording.load("1a6737804/hf-search-none"))
    private val client =
        Pm3Client.get(File(InstrumentationRegistry.getInstrumentation().targetContext.noBackupFilesDir, "client"))
    private val closed = CountDownLatch(1)

    private inner class SlowLink : ProxmarkLink {
        private val socket = proxmark.address.split(":").let { (host, port) -> Socket(host, port.toInt()) }

        override fun read(): ByteArray? {
            // Longer than the 20 ms that the client allows within a reply.
            Thread.sleep(30)
            val piece = ByteArray(5)
            val size = try { socket.getInputStream().read(piece) } catch (_: IOException) { -1 }
            return if (size < 0) null else piece.copyOf(size)
        }

        override fun write(bytes: ByteArray) = socket.getOutputStream().write(bytes)
        override fun close() = socket.close()
    }

    private val bridge = SocketBridge(SlowLink()) { closed.countDown() }

    private fun <T> Future<T>.await(): T = get(60, TimeUnit.SECONDS)

    @After
    fun close() {
        bridge.close()
        proxmark.close()
    }

    @Test
    fun aSearchWorksAlthoughRepliesArriveInPieces() {
        assertThat(client.connectSocket(bridge.name).await().connected).isTrue()
        // The listener has gone, so nobody else can connect.
        LocalSocket().use { second ->
            assertThrows(IOException::class.java) { second.connect(LocalSocketAddress(bridge.name)) }
        }
        val result = client.execute("hf search").await()
        assertThat(result.lines.joinToString("\n")).contains("No known/supported 13.56 MHz tags found")
        assertThat(result.lines.filter { "Received packet frame" in it }).isEmpty()
        assertThat(proxmark.unknown).isEmpty()

        // The client notices when the link ends. The next connection resets it for the other tests.
        bridge.close()
        assertThat(closed.await(10, TimeUnit.SECONDS)).isTrue()
        assertThat(client.connect("127.0.0.1:1").await().connected).isFalse()
    }

    @Test
    fun aBridgeWithoutAClientCanBeClosed() {
        bridge.close()
        assertThat(closed.await(10, TimeUnit.SECONDS)).isTrue()
    }
}
