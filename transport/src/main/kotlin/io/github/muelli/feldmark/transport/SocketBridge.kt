// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.transport

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Process
import io.github.muelli.feldmark.log.Log
import java.io.Closeable
import java.io.IOException
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * Lets the client open a [link] as `socket:<name>`. The name is random, only this app's own user may
 * connect, and after the first connection nothing listens any more. [onClosed] is called once, when
 * either side has ended.
 */
class SocketBridge(private val link: ProxmarkLink, private val onClosed: () -> Unit) : Closeable {
    val name: String = ByteArray(16).also { SecureRandom().nextBytes(it) }.toHexString()
    private val server = LocalServerSocket(name)
    @Volatile private var closed = false
    @Volatile private var client: LocalSocket? = null

    private val sender = thread(name = "bridge-tx", isDaemon = true) {
        try {
            accept()?.let(::serve)
        } catch (e: IOException) {
            Log.debug(TAG) { "ended: $e" }
        } finally {
            link.close()
            Log.debug(TAG) { "closed" }
            onClosed()
        }
    }

    private fun accept(): LocalSocket? = server.use {
        while (true) {
            val socket = it.accept()
            val uid = socket.peerCredentials.uid
            if (closed) {
                socket.close()
                return null
            }
            if (uid == Process.myUid()) return socket
            Log.warn(TAG) { "refused a connection from user $uid" }
            socket.close()
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    private fun serve(socket: LocalSocket) = socket.use {
        Log.debug(TAG) { "client connected" }
        client = socket
        thread(name = "bridge-rx", isDaemon = true) { receive(socket) }
        val buffer = ByteArray(BUFFER)
        while (true) {
            val size = socket.inputStream.read(buffer)
            if (size < 0) break
            link.write(buffer.copyOf(size))
        }
    }

    private fun receive(socket: LocalSocket) {
        val frames = FrameAssembler()
        try {
            while (true) {
                val ready = frames.add(link.read() ?: break)
                if (ready.isNotEmpty()) socket.outputStream.write(ready)
            }
            Log.debug(TAG) { "the link ended" }
        } catch (e: IOException) {
            Log.debug(TAG) { "the client is gone: $e" }
        }
        end(socket)
    }

    // Closing does not wake a thread that reads the socket. This does.
    private fun end(socket: LocalSocket) {
        try {
            socket.shutdownInput()
            socket.shutdownOutput()
        } catch (_: IOException) {
            // It has ended already.
        }
    }

    /** Waits until everything the client wrote before it closed its end is on its way. */
    fun drain(timeoutMs: Long) = sender.join(timeoutMs)

    override fun close() {
        closed = true
        val socket = client
        if (socket != null) return end(socket)
        // Closing the listener does not wake a thread that waits in accept(). A connection does.
        try {
            LocalSocket().use { it.connect(LocalSocketAddress(name)) }
        } catch (_: IOException) {
            // Nothing listens any more.
        }
    }

    private companion object {
        const val TAG = "Bridge"
        const val BUFFER = 8192
    }
}
