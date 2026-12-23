// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.pm3

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Test

class QueueTest {
    /** `wait` runs until it is stopped, like a long client command. */
    private class FakeNative : Native {
        val commands = mutableListOf<String>()
        val waiting = CountDownLatch(1)
        @Volatile var stop = false
        @Volatile var connected = true
        var closed = false

        override fun open(home: ByteArray, frames: Native.Frames) = true
        override fun isConnected() = connected
        var keptAlive = 0
        override fun keepAlive() = ++keptAlive
        override fun close() { closed = true }
        override fun setAborting(aborting: Boolean) { stop = aborting }
        @Volatile var breaks = 0
        override fun breakLoop() { breaks++ }
        override fun run(command: ByteArray, output: Native.Output): Int {
            val text = command.decodeToString()
            commands += text
            output.onOutput("$text\n".encodeToByteArray())
            if (text == "crash") error("broken")
            // Lines from the Proxmark keep the client from looking for a key press.
            if (text == "noise") {
                waiting.countDown()
                val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
                while (breaks < 2 && System.nanoTime() < end) Thread.sleep(1)
                return 0
            }
            if (text != "wait") return if (stop) CommandResult.ABORTED else 0
            waiting.countDown()
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            while (!stop && System.nanoTime() < end) Thread.sleep(1)
            return if (stop) CommandResult.ABORTED else 0
        }
    }

    private val native = FakeNative()
    private val client = Pm3Client(File("build/tmp/client"), breakAfterMs = 100) { native }

    private fun Execution.await(): CommandResult = get(30, TimeUnit.SECONDS)

    @Test
    fun commandsRunInOrderAndReportTheirOutput() {
        val first = client.execute("one")
        val second = client.execute("two")
        assertThat(second.await()).isEqualTo(CommandResult(0, listOf("two"), connected = true))
        assertThat(first.await().lines).containsExactly("one")
        assertThat(native.commands).containsExactly("one", "two").inOrder()
    }

    @Test
    fun aStopEndsTheRunningCommandAndNotTheNextOne() {
        val long = client.execute("wait")
        val next = client.execute("next")
        assertThat(native.waiting.await(20, TimeUnit.SECONDS)).isTrue()
        long.abort()
        assertThat(long.await().code).isEqualTo(CommandResult.ABORTED)
        assertThat(next.await().code).isEqualTo(0)
    }

    @Test
    fun aStopThatTheClientDoesNotSeeGoesToTheProxmarkUntilTheCommandEnds() {
        val long = client.execute("noise")
        assertThat(native.waiting.await(20, TimeUnit.SECONDS)).isTrue()
        assertThat(native.breaks).isEqualTo(0)
        long.abort()
        long.abort()
        long.await()
        val next = client.execute("next")
        assertThat(next.await().code).isEqualTo(0)
        Thread.sleep(400)
        assertThat(native.breaks).isEqualTo(2)
    }

    @Test
    fun aStoppedCommandInTheQueueNeverStarts() {
        val long = client.execute("wait")
        val queued = client.execute("queued")
        assertThat(native.waiting.await(20, TimeUnit.SECONDS)).isTrue()
        queued.abort()
        assertThat(native.stop).isFalse()
        long.abort()
        assertThat(queued.await().code).isEqualTo(CommandResult.ABORTED)
        assertThat(native.commands).containsExactly("wait")
    }

    @Test
    fun aLateStopHasNoEffect() {
        val done = client.execute("one")
        done.await()
        done.abort()
        assertThat(client.execute("two").await().code).isEqualTo(0)
    }

    @Test
    fun aCheckSendsNothing() {
        // Before the first command there is no client to ask.
        assertThat(client.check().await().connected).isFalse()
        client.execute("one").await()
        assertThat(client.check().await().connected).isTrue()
        native.connected = false
        assertThat(client.check().await().connected).isFalse()
        assertThat(native.commands).containsExactly("one")
    }

    @Test
    fun onlyAnOpenNetworkConnectionIsKeptAlive() {
        client.connectSocket("0".repeat(32)).await()
        assertThat(native.keptAlive).isEqualTo(0)
        client.connect("127.1").await()
        assertThat(native.keptAlive).isEqualTo(1)
        native.connected = false
        client.connect("127.1").await()
        assertThat(native.keptAlive).isEqualTo(1)
    }

    @Test
    fun theQueueGoesOnAfterAFailure() {
        assertThat(runCatching { client.execute("crash").await() }.isFailure).isTrue()
        native.connected = false
        assertThat(client.execute("two").await().connected).isFalse()
        client.close().await()
        assertThat(native.closed).isTrue()
    }
}
