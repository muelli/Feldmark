// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.log.LogFiles
import io.github.muelli.feldmark.pm3.Pm3Client
import io.github.muelli.feldmark.replay.Recording
import io.github.muelli.feldmark.replay.ReplayServer
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import org.junit.Test

/** The native client without hardware: it loads, runs commands and reports failures. */
class Pm3ClientTest {
    private val client =
        Pm3Client.get(File(InstrumentationRegistry.getInstrumentation().targetContext.noBackupFilesDir, "client"))

    private fun <T> Future<T>.await(): T = get(60, TimeUnit.SECONDS)

    @Test
    fun theClientNamesThePinnedCommit() {
        val streamed = mutableListOf<String>()
        val result = client.execute("hw version") { synchronized(streamed) { streamed += it } }.await()
        assertThat(result.lines.joinToString("\n")).containsMatch("Iceman/pinned/[0-9a-f]{9}")
        assertThat(streamed).isEqualTo(result.lines)
    }

    @Test
    fun withoutAProxmarkStatusFails() {
        assertThat(client.execute("hw status").await().succeeded).isFalse()
    }

    @Test
    fun aRefusedConnectionIsReportedAndTheClientGoesOn() {
        assertThat(client.connect("127.0.0.1:1").await().connected).isFalse()
        assertThat(client.execute("hw version").await().lines).isNotEmpty()
    }

    /** Each line that the Proxmark prints makes the client wait on, without a look at the stop. */
    @Test
    fun aStopWorksWhileTheProxmarkKeepsPrinting() {
        val readCard = 0x0385
        ReplayServer(Recording.load("1a6737804/device"), noisy = readCard).use { server ->
            assertThat(client.connect(server.address).await().connected).isTrue()
            val printing = CountDownLatch(1)
            val search = client.execute("hf 14a reader") { if ("Failed at fast selecting" in it) printing.countDown() }
            assertThat(printing.await(30, TimeUnit.SECONDS)).isTrue()
            search.abort()
            assertThat(search.await().connected).isTrue()
            client.close().await()
        }
    }

    /** The recording has keys that only an attack finds. The client looks for a stop in some of its steps only. */
    @Test
    fun noAttackStartsAfterAStop() {
        val dictionary = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "keys.dic")
        dictionary.writeText("B0B1B2B3B4B5\nFFFFFFFFFFFF\nA0A1A2A3A4A5\n")
        val checkKeys = 0x0625
        ReplayServer(Recording.load("1a6737804/classic-keys"), late = checkKeys).use { server ->
            assertThat(client.connect(server.address).await().connected).isTrue()
            val secondRound = CountDownLatch(1)
            val search = client.execute("hf mf autopwn -v -f $dictionary") { if ("Running strategy 2" in it) secondRound.countDown() }
            assertThat(secondRound.await(60, TimeUnit.SECONDS)).isTrue()
            search.abort()
            val output = search.await().lines.joinToString("\n")
            assertThat(output).contains("found valid key")
            assertThat(output).doesNotContain("5EC2E700000B")
            assertThat(output).doesNotContain("Dumping card content")
            client.close().await()
        }
    }

    /** Over Bluetooth, a request or its answer can get lost. The client would wait for 24 minutes. */
    @Test
    fun aLostListOfKeysIsSentAgain() {
        ReplayServer(Recording.load("1a6737804/classic-keys"), lost = 0x0625).use { server ->
            assertThat(client.connect(server.address).await().connected).isTrue()
            val output = client.execute("hf mf autopwn -v").await().lines.joinToString("\n")
            assertThat(output).contains("The Proxmark does not answer")
            assertThat(output).contains("found valid key")
            client.close().await()
        }
    }

    /** The Proxmark names the keys only at the end of a round. */
    @Test
    fun aStopKeepsTheKeysOfTheRound() {
        val dictionary = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "many.dic")
        dictionary.writeText((1..200).joinToString("\n") { "5EC2E8%06X".format(it) })
        ReplayServer(Recording.load("1a6737804/classic-keys")).use { server ->
            assertThat(client.connect(server.address).await().connected).isTrue()
            val secondList = CountDownLatch(2)
            val aborted = CountDownLatch(1)
            val search = client.execute("hf mf autopwn -v -f $dictionary") {
                if ("Chunk" in it) secondList.countDown()
                if (secondList.count == 0L) aborted.await(30, TimeUnit.SECONDS)
            }
            assertThat(secondList.await(60, TimeUnit.SECONDS)).isTrue()
            search.abort()
            aborted.countDown()
            val output = search.await().lines.joinToString("\n")
            assertThat(output).doesNotContain("Running strategy 2")
            assertThat(output).contains("found valid key")
            client.close().await()
        }
    }

    /** Collecting nonces takes the Proxmark 2.9 s, and the client gives up after 3.0 s. The way through the air takes more. */
    @Test
    fun theHardnestedAttackWaitsForALateAnswer() {
        val acquire = 0x0613
        // "Stopped with the button", as the shortest answer that the client understands.
        val stopped = Recording.parse("> 504d3361008013066133\n< 504d33620080fb0013066233").exchanges
        ReplayServer(Recording(Recording.load("1a6737804/device").exchanges + stopped), late = acquire).use { server ->
            assertThat(client.connect(server.address).await().connected).isTrue()
            val output = client.execute("hf mf hardnested --blk 0 -a -k A0A1A2A3A4A5 --tblk 4 --ta --tk A0A1A2A3A4A5").await().lines.joinToString("\n")
            assertThat(output).contains("Button pressed")
            assertThat(output).doesNotContain("No response")
            client.close().await()
        }
    }

    /** The attack ended at the first lost message, after minutes of work. */
    @Test
    fun theHardnestedAttackAsksAgain() {
        // An answer without nonces, then "stopped with the button".
        val answers = Recording.parse(
            """
            > 504d33610e80130600000400010000000000000000006133
            < 504d33620680000013060102030400006233
            > 504d33610e80130600000400000000000000000000006133
            < 504d33620080fb0013066233
            """.trimIndent(),
        ).exchanges
        ReplayServer(Recording(Recording.load("1a6737804/device").exchanges + answers), lost = 0x0613).use { server ->
            assertThat(client.connect(server.address).await().connected).isTrue()
            val output = client.execute("hf mf hardnested --blk 0 -a -k A0A1A2A3A4A5 --tblk 4 --ta --tk A0A1A2A3A4A5").await().lines.joinToString("\n")
            assertThat(output).contains("The Proxmark does not answer")
            assertThat(output).contains("Button pressed")
            client.close().await()
        }
    }

    /** The client's own test: it makes up a key and the answers of a card, and finds the key. */
    @Test
    fun theHardnestedAttackHasItsTables() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        ClientDictionaries(context).install(File(context.noBackupFilesDir, "client"))
        // The client notes how long its test took.
        val statistics = File(context.noBackupFilesDir, "client/hardnested_stats.txt")
        val output = client.execute("hf mf hardnested -t --tk a0a1a2a3a4a5").get(5, TimeUnit.MINUTES).lines.joinToString("\n")
        assertThat(statistics.delete()).isTrue()
        assertThat(output).doesNotContain("can't find")
        assertThat(output).contains("351 LZ4")
        assertThat(output).containsMatch("Key found: +A0A1A2A3A4A5")
    }

    /** Over Wi-Fi, the client talks to the Proxmark by itself. */
    @Test
    fun theLogHasTheFramesOfANetworkConnection() {
        ReplayServer(Recording.load("1a6737804/device")).use { server ->
            assertThat(client.connect(server.address).await().connected).isTrue()
            client.close().await()
        }
        val storage = LogStorage(InstrumentationRegistry.getInstrumentation().targetContext)
        val frames = LogFiles.read(storage.dir, 5000) { it.tag == "Wifi" }.map { it.message }
        // The heads of a request and of an answer.
        assertThat(frames.any { it.startsWith("tx ") && "50 4D 33 61" in it }).isTrue()
        assertThat(frames.any { it.startsWith("rx ") && "50 4D 33 62" in it }).isTrue()
    }

    @Test
    fun theClientWritesNoLogFileOfItsOwn() {
        client.execute("hw version").await()
        val home = File(InstrumentationRegistry.getInstrumentation().targetContext.noBackupFilesDir, "client")
        val resources = File(home, ".proxmark3/resources")
        val files = home.walk().onEnter { it != resources }.filter { it.isFile && it.extension == "txt" }
        assertThat(files.toList()).isEmpty()
    }
}
