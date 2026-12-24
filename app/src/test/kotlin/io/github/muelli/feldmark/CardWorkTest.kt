// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.engine.FakeHost
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.Tag
import io.github.muelli.feldmark.store.SectorKeys
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class CardWorkTest {

    @get:Rule
    val compose = createComposeRule()

    private val folder = createTempDirectory().toFile()
    private val client = folder.resolve("client")
    private val host = FakeHost()
    private val files = FakeFiles()
    private val tag = Tag(Family.MIFARE_CLASSIC, "MIFARE Classic 1K", "9A 3B 5C 7D")
    private lateinit var library: LibraryViewModel

    @Before
    fun show() {
        host.connected()
        client.mkdirs()
        library = testLibrary(folder, files, host.session)
        compose.setContent {
            MaterialTheme {
                val engine by host.session.state.collectAsState()
                CardScreen(library, engine, host.session::stop)
            }
        }
        library.save(tag)
        compose.waitForIdle()
    }

    @After
    fun clean() { folder.deleteRecursively() }

    private fun say(vararg lines: String) {
        lines.forEach { host.engine.ui.onLine(host.engine.lastId, it) }
        compose.waitForIdle()
    }

    private fun answer(vararg lines: String, code: Int = 0) {
        say(*lines)
        host.engine.finish(code)
        compose.waitForIdle()
    }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    private fun sayAllKeys() = say(
        *(0 until 16).flatMap { sector ->
            "AB".map { "[+] Target sector %3d key type %c -- found valid key [ FFFFFFFFFFFF ]".format(sector, it) }
        }.toTypedArray(),
    )

    private val command get() = host.engine.calls.last()
    private val file get() = File(command.substringAfterLast(' '))
    private val keys get() = library.state.value.open!!.keys

    @Test
    fun findKeysAndReadTheCard() {
        val dictionary = Uri.parse("content://test/dictionary")
        files.content[dictionary] = ImportedFile("door.dic", "B0B1B2B3B4B5\n".encodeToByteArray())
        library.importDictionary(dictionary)

        tap("Find keys and read card")
        compose.onNodeWithText("Looking for the card").assertIsDisplayed()
        assertThat(command).isEqualTo("hf 14a reader")
        answer("[+]  UID: 9A 3B 5C 7D ")

        assertThat(command).startsWith("hf mf autopwn -v -f ")
        val used = file
        assertThat(used.readText()).isEqualTo("B0B1B2B3B4B5\nFFFFFFFFFFFF\nA0A1A2A3A4A5\n")
        say("[=] --- Enter nested key recovery mode -----------------------------", "[=] Sector   1 key type A")
        compose.onNodeWithText("Nested attack: sector 1, key A").assertIsDisplayed()
        say("[+] Target sector   1 key type A -- found valid key [ 5EC2E7000001 ]")
        compose.onNodeWithText("1 of 32 keys known").assertIsDisplayed()
        // On the disk at once: the rest can take long, and the phone may turn off.
        assertThat(folder.walk().single { it.name == "keys.txt" }.readText()).isEqualTo("1 A 5EC2E7000001\n")

        client.resolve("hf-mf-9A3B5C7D-key.bin").writeBytes(ByteArray(192) { 0xFF.toByte() })
        client.resolve("hf-mf-9A3B5C7D-dump.bin").writeBytes(ByteArray(1024))
        client.resolve("hf-mf-9A3B5C7D-dump.json").writeText("{}")
        client.resolve("hf-mf-11223344-dump.bin").writeBytes(ByteArray(1024))
        answer()
        compose.onNodeWithText("Not the whole card was read", substring = true).assertIsDisplayed()
        compose.onNodeWithText("hf-mf-9A3B5C7D-dump.bin").performScrollTo().assertIsDisplayed()
        assertThat(keys).containsExactly(SectorKeys(1, "5EC2E7000001", null))
        // Copies of keys do not stay behind, and the files of other cards are not touched.
        assertThat(client.list()).asList().containsExactly("hf-mf-11223344-dump.bin")
        assertThat(used.exists()).isFalse()
    }

    @Test
    fun aLongSearchShowsThatItGoesOn() {
        tap("Find keys and read card")
        compose.onNodeWithText("Time: 00:0", substring = true).assertIsDisplayed()
        answer("[+]  UID: 9A 3B 5C 7D ")
        say("[+] loaded 64 hardcoded keys", "[+] Loaded 106 keys from dictionary file `feldmark.dic`")
        say("[=] --- Enter dictionary recovery mode -----------------------------", "[=] Running strategy 1")
        compose.onNodeWithText("Round 1 of 2: 0 of 170 keys tried").assertIsDisplayed()
        say("[=] Chunk 61.5s | found 3/32 keys (85)")
        compose.onNodeWithText("Round 1 of 2: 85 of 170 keys tried").assertIsDisplayed()
        // The client names them only at the end of the round.
        compose.onNodeWithText("3 of 32 keys known").assertIsDisplayed()
        // The second round counts from zero, and may find fewer.
        say("[=] Chunk 61.5s | found 20/32 keys (85)", "[=] Running strategy 2", "[=] Chunk 61.5s | found 4/32 keys (85)")
        compose.onNodeWithText("Round 2 of 2: 85 of 170 keys tried").assertIsDisplayed()
        compose.onNodeWithText("20 of 32 keys known").assertIsDisplayed()
        say("[=] --- Enter nested key recovery mode -----------------------------")
        compose.onNodeWithText("Round", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Time: 00:0", substring = true).assertIsDisplayed()
    }

    /** Runs a search that finds one key, and returns the keys that it tried. */
    private fun search(vararg lines: String): List<String> {
        tap("Find keys and read card")
        answer("[+]  UID: 9A 3B 5C 7D ")
        val tried = file.readLines()
        say("[+] Loaded 100 keys from dictionary file `feldmark.dic`", *lines)
        answer("[+] Target sector   0 key type A -- found valid key [ A0A1A2A3A4A5 ]")
        return tried
    }

    @Test
    fun aSecondSearchOnlyTriesNewKeys() {
        val all = listOf("FFFFFFFFFFFF", "A0A1A2A3A4A5")
        val chunk = "[=] Chunk 61.5s | found 1/32 keys (50)"
        val known = listOf("A0A1A2A3A4A5")
        val round = arrayOf(chunk, chunk)
        // Not all keys were tried, or not on the card. The first round leaves out most sectors.
        assertThat(search(chunk)).isEqualTo(all)
        assertThat(search(*round, chunk)).isEqualTo(all.reversed())
        assertThat(search(*round, chunk, "[#] chkKey: Failed at fast selecting the card!", chunk)).isEqualTo(all.reversed())
        assertThat(search(*round, *round)).isEqualTo(all.reversed())
        assertThat(search(*round, *round)).isEqualTo(known)

        val dictionary = Uri.parse("content://test/dictionary")
        files.content[dictionary] = ImportedFile("door.dic", "B0B1B2B3B4B5\n".encodeToByteArray())
        library.importDictionary(dictionary)
        compose.waitForIdle()
        assertThat(search(*round)).isEqualTo(known + "B0B1B2B3B4B5")
    }

    @Test
    fun aLowBatteryIsNamedBeforeLongWork() {
        val warning = "The battery of the Proxmark is at 9 %. Charge it before long work."
        fun charge(level: Int) = "[#]   Charge.............. $level %  3.60 V  23.5 C  discharging 280 mA, ~0 h 30 min left"
        host.session.execute("hw status")
        answer(charge(80))
        compose.onNodeWithText(warning).assertDoesNotExist()
        tap("Find keys and read card")
        answer("[+]  UID: 9A 3B 5C 7D ")
        assertThat(command).isEqualTo("hw status")
        answer(charge(9))
        assertThat(command).startsWith("hf mf autopwn")
        compose.onNodeWithText(warning).assertIsDisplayed()
    }

    @Test
    fun aHotBatteryIsNamedBeforeLongWork() {
        val warning = "The battery of the Proxmark is at 47 °C while it charges."
        host.session.execute("hw status")
        answer("[#]   Charge.............. 60 %  3.98 V  47.7 C  discharging 240 mA, ~1 h 9 min left")
        compose.onNodeWithText(warning, substring = true).assertDoesNotExist()
        host.session.execute("hw status")
        answer("[#]   Charge.............. 60 %  3.98 V  47.7 C  charging 250 mA")
        compose.onNodeWithText(warning, substring = true).assertIsDisplayed()
    }

    @Test
    fun aCardOutOfReachIsNamedDuringTheSearch() {
        tap("Find keys and read card")
        answer("[+]  UID: 9A 3B 5C 7D ")
        say("[+] loaded 64 hardcoded keys", "[=] --- Enter dictionary recovery mode -----------------------------")
        val miss = "[#] chkKey: Failed at fast selecting the card!"
        val hint = "The card does not answer. Move it a little on the antenna, then hold it still."
        // One can happen with a good card too.
        say(miss)
        compose.onNodeWithText(hint).assertDoesNotExist()
        repeat(20) { say(miss) }
        compose.onNodeWithText(hint).assertIsDisplayed()
        say("[=] Chunk 61.5s | found 3/32 keys (64)")
        compose.onNodeWithText(hint).assertDoesNotExist()
    }

    @Test
    fun aBusyProxmarkIsNamedAndCanBeStopped() {
        host.session.execute("lf search")
        compose.onNodeWithText("The Proxmark is still busy with another command.").assertIsDisplayed()
        compose.onNodeWithText("Find keys and read card").assertDoesNotExist()
        tap("Stop")
        assertThat(command).isEqualTo("abort")
        host.engine.finish(code = -5)
        tap("Find keys and read card")
        assertThat(command).isEqualTo("hf 14a reader")
    }

    @Test
    fun onlyAWholeCardCountsAsRead() {
        val partial = "[-] Dump file is \u001B[31mPARTIAL\u001B[0m complete"
        for ((line, code) in listOf(partial to 0, "" to -29, "" to 0)) {
            tap("Find keys and read card")
            answer("[+]  UID: 9A 3B 5C 7D ")
            sayAllKeys()
            client.resolve("hf-mf-9A3B5C7D-dump.bin").writeBytes(ByteArray(1024))
            answer(line, code = code)
            val whole = line.isEmpty() && code == 0
            compose.onNodeWithText("Card read, dump saved").run { if (whole) assertIsDisplayed() else assertDoesNotExist() }
            compose.onNodeWithText("Not the whole card was read", substring = true).run { if (whole) assertDoesNotExist() else assertIsDisplayed() }
        }
    }

    @Test
    fun aScreenThatReloadsInBetweenDoesNotTakeTheDump() {
        tap("Find keys and read card")
        answer("[+]  UID: 9A 3B 5C 7D ")
        sayAllKeys()
        client.resolve("hf-mf-9A3B5C7D-dump.bin").writeBytes(ByteArray(1024))
        // Right after the command, before the work goes on.
        val reload = CoroutineScope(Dispatchers.Unconfined).launch {
            host.session.state.first { !it.running }
            library.open("mifare_classic-9a3b5c7d")
        }
        answer()
        assertThat(reload.isCompleted).isTrue()
        compose.onNodeWithText("Card read, dump saved").assertIsDisplayed()
        compose.onNodeWithText("hf-mf-9A3B5C7D-dump.bin").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun anotherCardIsNotTouched() {
        tap("Find keys and read card")
        answer("[+]  UID: 11 22 33 44 ")
        compose.onNodeWithText("This is a different card", substring = true).assertIsDisplayed()
        assertThat(command).isEqualTo("hf 14a reader")
        tap("Find keys and read card")
        answer()
        compose.onNodeWithText("No card found", substring = true).assertIsDisplayed()
    }

    @Test
    fun stoppingKeepsTheKeysSoFar() {
        tap("Find keys and read card")
        answer("[+]  UID: 9A 3B 5C 7D ")
        say("[+] Target sector   0 key type B -- found valid key [ B0B1B2B3B4B5 ]")
        tap("Stop")
        assertThat(command).isEqualTo("abort")
        answer(code = -5)
        compose.onNodeWithText("Stopped. Keys found so far are saved.").assertIsDisplayed()
        assertThat(keys).containsExactly(SectorKeys(0, null, "B0B1B2B3B4B5"))
    }

    @Test
    fun keysFromAReader() {
        tap("Get keys from a reader")
        assertThat(command).startsWith("hf mf eload --1k -f ")
        assertThat(file.length()).isEqualTo(1024)
        answer()
        assertThat(command).isEqualTo("hf mf sim --1k -u 9A3B5C7D -i -x -e")
        compose.onNodeWithText("Hold the Proxmark to the reader", substring = true).assertIsDisplayed()
        say("[=] Reader is trying authenticate with: Key A, sector 01: [5ec2e7000001]")
        compose.onNodeWithText("1 of 32 keys known").assertIsDisplayed()
        tap("Stop")
        answer()
        compose.onNodeWithText("Ended. The keys that the reader used are saved.").assertIsDisplayed()
        assertThat(keys).containsExactly(SectorKeys(1, "5EC2E7000001", null))
    }

    @Test
    fun readingNeedsAKey() {
        compose.onNodeWithText("Read card with known keys").assertIsNotEnabled()
        val dump = Uri.parse("content://test/dump")
        files.content[dump] = ImportedFile("card.bin", ByteArray(1024) { 0xFF.toByte() })
        library.importDump(dump)
        compose.waitForIdle()
        compose.onNodeWithText("Read card with known keys").assertIsEnabled()
        tap("Read card with known keys")
        answer("[+]  UID: 9A 3B 5C 7D ")
        assertThat(command).startsWith("hf mf dump --1k -k ")
        assertThat(file.length()).isEqualTo(192)
        answer(code = -10)
        compose.onNodeWithText("Ended without a dump", substring = true).assertIsDisplayed()
    }

    @Test
    fun filesFromWorkThatOutlivedTheAppAreFetched() {
        client.resolve("hf-mf-9A3B5C7D-dump-001.bin").writeBytes(ByteArray(1024))
        client.resolve("hf-mf-9A3B5C7D-key.bin").writeBytes(ByteArray(192) { 7 })
        library.close()
        library.open("mifare_classic-9a3b5c7d")
        compose.waitForIdle()
        compose.onNodeWithText("hf-mf-9A3B5C7D-dump-001.bin").performScrollTo().assertIsDisplayed()
        assertThat(keys).hasSize(16)
    }

    @Test
    fun withoutAProxmarkItSaysWhatIsMissing() {
        host.session.disconnect()
        compose.waitForIdle()
        compose.onNodeWithText("Connect a Proxmark", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Find keys and read card").assertDoesNotExist()
    }
}
