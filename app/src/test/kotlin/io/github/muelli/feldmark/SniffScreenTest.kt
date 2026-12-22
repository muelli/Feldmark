// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.Context
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.engine.FakeHost
import io.github.muelli.feldmark.store.Action
import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class SniffScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val folder = createTempDirectory().toFile()
    private val host = FakeHost()
    private val files = FakeFiles()
    private lateinit var sniff: SniffViewModel

    @Before
    fun show() {
        host.connected()
        val preferences = RuntimeEnvironment.getApplication().getSharedPreferences("test", Context.MODE_PRIVATE)
        val connect = ConnectViewModel(host.session, preferences, { null }) { true }
        testJournal(folder).follow(host.session)
        sniff = testSniff(host.session, folder, files)
        compose.setContent {
            MaterialTheme {
                StartScreen(connect, IdentifyViewModel(host.session, testJournal(folder)), testLibrary(session = host.session), sniff, testTerminal(host.session), testDevice(host.session), onOpenLog = {})
            }
        }
        tap("Sniff")
    }

    @After
    fun clean() { folder.deleteRecursively() }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    private fun answer(vararg lines: String, code: Int = 0) {
        lines.forEach { host.engine.ui.onLine(host.engine.lastId, it) }
        host.engine.finish(code)
        compose.waitForIdle()
    }

    private fun sees(text: String) {
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(text, substring = true))
        compose.onNode(hasText(text, substring = true)).assertIsDisplayed()
    }

    private val command get() = host.engine.calls.last()
    private val log get() = testEngagement(folder).list()

    @Test
    fun aMifareClassicWithItsKey() {
        tap("Start")
        assertThat(command).isEqualTo("hf 14a sniff -i")
        compose.onNodeWithText("Listening. Use the card at the reader, then tap Stop.").assertIsDisplayed()
        compose.onNodeWithText("iCLASS").assertIsNotEnabled()
        tap("Stop")
        assertThat(command).isEqualTo("abort")
        answer("[=] Done!")
        assertThat(command).isEqualTo("hf mf list")
        answer(
            "    3940318 |    3945022 | Rdr |44  70! 9A! 44                 |     | ",
            "            |            |  *  |   key A0A1A2A3A4A5 prng WEAK  |     |",
            "            |            |  *  |30  00  02  A8                 |  ok | READBLOCK(0)",
        )
        assertThat(command).isEqualTo("trace save -1 -f $folder/client/feldmark-sniff.trace")
        File(command.substringAfter("-f ")).writeText("trace")
        answer()
        sees("Recorded")
        sees("A0A1A2A3A4A5")
        sees("Reader: READBLOCK(0)")
        sees("Decrypted: 30 00 02 A8")
        assertThat(folder.resolve("client").list()).isEmpty()

        val target = Uri.parse("content://test/trace")
        compose.onNodeWithText("Export for the desktop client").assertIsDisplayed()
        sniff.export(target)
        compose.waitForIdle()
        assertThat(files.content.getValue(target).content.decodeToString()).isEqualTo("trace")

        assertThat(log.map { it.action to it.command.substringBefore(" -f") }).containsExactly(
            Action.SNIFF to "hf 14a sniff -i", Action.SNIFF to "hf mf list", Action.SNIFF to "trace save -1", Action.SNIFF to "",
        ).inOrder()
        assertThat(log.first().result).isEqualTo("stopped")
        assertThat(log.last().result).isEqualTo("mifare classic: done, 1 messages, keys: 1")
    }

    @Test
    fun onlyTheButtonEndsAnIclassSniff() {
        tap("iCLASS")
        tap("Start")
        assertThat(command).isEqualTo("hf iclass sniff")
        sees("then press the button on the Proxmark")
        compose.onNodeWithText("Stop").assertDoesNotExist()
        answer()
        assertThat(command).isEqualTo("hf iclass list")
        answer("[+] Recorded activity ( 0 bytes )")
        sees("Nothing was recorded. Try another position.")
        compose.onNodeWithText("Export for the desktop client").assertDoesNotExist()
    }

    @Test
    fun aBadgeCanBeSaved() {
        tap("125 kHz badge")
        tap("Start")
        assertThat(command).isEqualTo("lf sniff")
        answer()
        assertThat(command).isEqualTo("lf search -1")
        answer("[=] Checking for known tags...", "[+] EM 410x ID 0102030405", "[+] Valid EM410x ID found!")
        sees("EM410x")
        tap("Save card")
        compose.onNodeWithText("Write to a T5577").assertIsDisplayed()
    }

    @Test
    fun aWriterGivesAwayItsPassword() {
        tap("T5577 writer")
        tap("Start")
        assertThat(command).isEqualTo("lf t55xx sniff")
        val write = "[+] Default pwd write       |   51243648 | 00148050 |  0  |   0  |  20 |  46 | 1001"
        answer(write, write.replace("00148050 |  0", "FF83C033 |  1"))
        compose.onNodeWithText("51243648").assertIsDisplayed()
        sees("Default pwd write, block 1, page 0")
    }

    @Test
    fun aFailureIsShown() {
        tap("Start")
        answer(code = -10)
        sees("That did not work.")
        assertThat(log.map { it.result }).containsExactly("error -10", "mifare classic: failed").inOrder()
        tap("ISO 15693")
        sees("Hold the Proxmark between")
    }
}
