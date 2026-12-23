// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.replay

import com.google.common.truth.Truth.assertThat
import java.net.Socket
import java.net.SocketTimeoutException
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test

class ReplayServerTest {
    private val server = ReplayServer(
        Recording.parse(
            """
            > ${request(1, "aa")}
            < ${reply(1, "01")}
            > ${request(2)}
            < ${reply(9, "02")}
            < ${reply(2, "03")}
            > ${request(1, "aa")}
            < ${reply(1, "04")}
            > ${request(1, "bb")}
            < ${reply(1, "05")}
            """.trimIndent(),
        ),
    )
    private var socket = connect()

    private fun connect() = Socket("127.0.0.1", server.address.substringAfter(':').toInt()).apply { soTimeout = 10_000 }

    @After
    fun close() {
        socket.close()
        server.close()
    }

    private fun send(frame: String) = socket.getOutputStream().write(frame.hexToByteArray())
    private fun receive(vararg frames: String) = frames.forEach {
        assertThat(socket.getInputStream().readNBytes(it.length / 2).toHexString()).isEqualTo(it)
    }

    @Test
    fun theSameSessionGetsTheSameReplies() {
        send(request(1, "aa"))
        receive(reply(1, "01"))
        send(request(2))
        receive(reply(9, "02"), reply(2, "03"))
        send(request(1, "aa"))
        receive(reply(1, "04"))
        assertThat(server.similar).isEmpty()
        assertThat(server.unknown).isEmpty()
    }

    @Test
    fun aNoisyRequestPrintsUntilTheNextOne() {
        ReplayServer(Recording.parse("> ${request(2)}\n< ${reply(2, "03")}"), noisy = 7).use { noisy ->
            socket.close()
            socket = Socket("127.0.0.1", noisy.address.substringAfter(':').toInt()).apply { soTimeout = 10_000 }
            val line = reply(0x0100, "0100" + "chkKey: Failed at fast selecting the card!".encodeToByteArray().toHexString())
            send(request(7))
            receive(line, line)
            send(request(2))
            val rest = StringBuilder()
            while (!rest.endsWith(reply(2, "03"))) rest.append(socket.getInputStream().readNBytes(1).toHexString())
            assertThat(rest.toString().replace(line, "")).isEqualTo(reply(2, "03"))
        }
    }

    @Test
    fun aRepeatedSessionStartsAgain() {
        repeat(2) {
            send(request(2))
            receive(reply(9, "02"), reply(2, "03"))
        }
    }

    @Test
    fun aRequestWithOtherDataMatchesByItsCommand() {
        send(request(1, "cc"))
        receive(reply(1, "01"))
        assertThat(server.similar.map { it.command }).containsExactly(1)
    }

    @Test
    fun aRequestWithOtherDataGetsTheRepliesOfTheMostSimilarOne() {
        send(request(1, "bbcc"))
        receive(reply(1, "05"))
    }

    @Test
    fun aLostRequestGetsNoReplyUntilItIsRepeated() {
        val recording = Recording.parse("> ${request(1)}\n< ${reply(1, "01")}")
        ReplayServer(recording, lost = 1).use { losing ->
            Socket("127.0.0.1", losing.address.substringAfter(':').toInt()).use { client ->
                fun ask() = client.getOutputStream().write(request(1).hexToByteArray())
                val answer = reply(1, "01").hexToByteArray()
                client.soTimeout = 10_000
                ask()
                assertThat(client.getInputStream().readNBytes(answer.size)).isEqualTo(answer)
                ask()
                client.soTimeout = 500
                assertThrows(SocketTimeoutException::class.java) { client.getInputStream().read() }
                client.soTimeout = 10_000
                ask()
                assertThat(client.getInputStream().readNBytes(answer.size)).isEqualTo(answer)
            }
        }
    }

    @Test
    fun anUnknownRequestGetsNoReplyAndTheNextOneWorks() {
        send(request(7) + request(1, "bb"))
        receive(reply(1, "05"))
        assertThat(server.unknown.map { it.command }).containsExactly(7)
    }

    @Test
    fun aNewConnectionStartsAtTheBeginning() {
        send(request(1, "aa"))
        receive(reply(1, "01"))
        socket.close()
        socket = connect()
        send(request(1, "aa"))
        receive(reply(1, "01"))
    }
}
