// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.replay

import io.github.muelli.feldmark.log.Log
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Plays the Proxmark of a [Recording] on a TCP port of this device.
 *
 * A request gets the replies of the next identical one in the recording. If there is none, it gets those of
 * the most similar request with the same command, because attacks may contain random numbers, and the app may send
 * keys in shorter lists. After the end the search goes on at the beginning, so a repeated command works. Without any match there is no reply, as from a
 * Proxmark that does not know the command.
 *
 * To a request with the command [noisy], it prints lines until the next request, as the firmware does while a card
 * is out of reach. The replies to the command [late] take longer than the client waits by default. The second request
 * with the command [lost] gets no reply.
 */
class ReplayServer(
    private val recording: Recording,
    port: Int = 0,
    private val noisy: Int? = null,
    private val late: Int? = null,
    private val lost: Int? = null,
) : Closeable {
    private val server = ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"))
    @Volatile private var client: Socket? = null
    private val _similar = CopyOnWriteArrayList<Frame>()
    private val _unknown = CopyOnWriteArrayList<Frame>()

    val address = "127.0.0.1:${server.localPort}"

    /** Requests that only matched by their command. */
    val similar: List<Frame> get() = _similar

    /** Requests without a match. */
    val unknown: List<Frame> get() = _unknown

    init {
        thread(name = "replay", isDaemon = true) {
            while (!server.isClosed) {
                try {
                    server.accept().use(::serve)
                } catch (e: IOException) {
                    Log.debug(TAG) { "connection ended: $e" }
                }
            }
        }
    }

    private fun serve(socket: Socket) {
        Log.debug(TAG) { "client connected" }
        client = socket
        socket.tcpNoDelay = true
        val input = socket.getInputStream().buffered()
        val output = socket.getOutputStream()
        var next = 0
        var losable = 0
        while (true) {
            val request = Frame.readRequest(input) ?: break
            Log.frame(TAG, "rx", request.bytes)
            if (request.command == noisy) {
                while (input.available() == 0) {
                    output.write(NOISE)
                    Thread.sleep(NOISE_MS)
                }
                continue
            }
            if (request.command == lost && ++losable == 2) continue
            val index = from(next).firstOrNull { recording.exchanges[it].request == request }
                ?: from(next).filter { recording.exchanges[it].request.command == request.command }
                    .maxByOrNull { recording.exchanges[it].request.common(request) }?.also { _similar += request }
            if (index == null) {
                Log.warn(TAG) { "not in the recording: $request" }
                _unknown += request
                continue
            }
            next = index + 1
            if (request.command == late) Thread.sleep(LATE_MS)
            for (reply in recording.exchanges[index].replies) {
                Log.frame(TAG, "tx", reply.bytes)
                output.write(reply.bytes)
            }
        }
        Log.debug(TAG) { "client gone" }
    }

    /** All exchanges, starting with [next]. */
    private fun from(next: Int) = recording.exchanges.indices.map { (next + it) % recording.exchanges.size }

    /** Also ends the connection. */
    override fun close() {
        server.close()
        client?.close()
    }

    private companion object {
        const val TAG = "Replay"
        const val NOISE_MS = 50L
        const val LATE_MS = 3500L
        // CMD_DEBUG_PRINT_STRING with FLAG_LOG
        val NOISE = "chkKey: Failed at fast selecting the card!".encodeToByteArray().let { text ->
            "PM3b".encodeToByteArray() + byteArrayOf((text.size + 2).toByte(), 0x80.toByte(), 0, 0, 0, 1, 1, 0) + text + "b3".encodeToByteArray()
        }
    }
}
