// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.engine.FakeHost
import io.github.muelli.feldmark.parser.Detail
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.Field
import io.github.muelli.feldmark.parser.Tag
import io.github.muelli.feldmark.store.Action
import io.github.muelli.feldmark.store.EngagementFormat
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class EngagementTest {

    @get:Rule
    val compose = createComposeRule()

    private val folder = createTempDirectory().toFile()
    private val host = FakeHost()
    private val log get() = testEngagement(folder).list()

    @After
    fun clean() { folder.deleteRecursively() }

    private fun answer(vararg lines: String, code: Int = 0) {
        lines.forEach { host.engine.ui.onLine(host.engine.lastId, it) }
        host.engine.finish(code)
        compose.waitForIdle()
    }

    @Test
    fun commandsAndConnections() {
        testJournal(folder).follow(host.session)
        // The client reports a success even if there is no Proxmark.
        host.session.connect("nobody")
        host.engine.finish(connected = false)
        host.connected("192.168.43.17")
        host.session.execute("hw version")
        host.engine.finish(code = -5)
        host.session.execute("hf search")
        host.die()
        assertThat(log.map { Triple(it.action, it.command, it.result) }).containsExactly(
            Triple(Action.CONNECT, "connect nobody", "failed"),
            Triple(Action.CONNECT, "connect 192.168.43.17", "ok"),
            Triple(Action.COMMAND, "hw version", "ok"),
            Triple(Action.COMMAND, "hw status", "ok"),
            Triple(Action.COMMAND, "hw version", "error -5"),
            Triple(Action.COMMAND, "hf search", "connection lost"),
        ).inOrder()
    }

    @Test
    fun aWriteNamesBothCards() {
        host.connected()
        testJournal(folder).follow(host.session)
        val library = testLibrary(folder, session = host.session)
        val badge = Tag(Family.HID_PROX, "HID Prox", details = listOf(Detail(Field.RAW, "2006ec0c86")))
        library.save(badge)
        library.edit { it.copy(name = "Office") }
        library.start(WorkKind.WRITE)
        val other = arrayOf("[=] Checking for known tags...", "[+] EM 410x ID 0102030405", "[+] Valid EM410x ID found!", "[+] Chipset... T55xx")
        answer(*other)
        library.confirm(WorkKind.WRITE, library.workState.value!!.overwrite!!)
        answer(*other)
        answer(code = -1)
        val commands = log.filter { it.command.isNotEmpty() }
        assertThat(commands.map { it.command }).containsExactly("lf search", "lf search", "lf hid clone -r 2006ec0c86").inOrder()
        assertThat(log.map { it.card }.distinct()).containsExactly("hid_prox-2006ec0c86")
        assertThat(log.map { it.cardName }.distinct()).containsExactly("Office")
        assertThat(commands.map { it.target }).containsExactly("", "EM410x 0102030405", "EM410x 0102030405").inOrder()
        assertThat(log.filter { it.command.isEmpty() }.map { it.result }).containsExactly("confirm", "failed").inOrder()
    }

    @Test
    fun aSearchNamesWhatItFound() {
        host.connected()
        testJournal(folder).follow(host.session)
        IdentifyViewModel(host.session, testJournal(folder)).identify()
        answer("[!] No known/supported 13.56 MHz tags found")
        answer("[=] Checking for known tags...", "[+] EM 410x ID 0102030405", "[+] Valid EM410x ID found!")
        assertThat(log.map { it.action }.distinct()).containsExactly(Action.IDENTIFY)
        assertThat(log.last().result).isEqualTo("done")
        assertThat(log.last().target).isEqualTo("EM410x 0102030405")
        assertThat(EngagementFormat.CSV.export(log, redact = true).decodeToString()).contains("EM410x 0102030405")
    }

    @Test
    fun theScreen() {
        testJournal(folder).follow(host.session)
        host.connected()
        val files = FakeFiles()
        val model = EngagementViewModel(testEngagement(folder), files, Dispatchers.Main.immediate)
        compose.setContent { MaterialTheme { EngagementScreen(model) {} } }
        compose.onNodeWithText("connect 192.168.43.17").assertIsDisplayed()

        compose.onNodeWithText("Export as CSV").performClick()
        compose.onNodeWithText("The numbers and names of the cards stay.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Redact keys and dumps").performClick()
        compose.onNodeWithText("The file will contain keys, passwords and card contents.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        val target = Uri.parse("content://test/log")
        model.export(target, EngagementFormat.CSV, redact = true)
        compose.onNodeWithText("Log exported").assertIsDisplayed()
        assertThat(files.content.getValue(target).content.decodeToString()).contains("connect 192.168.43.17,ok")

        compose.onNodeWithText("Delete log").performClick()
        compose.onNodeWithText("Delete the whole engagement log?").assertIsDisplayed()
        compose.onNodeWithText("Delete for good").performClick()
        compose.onNodeWithText("Nothing yet.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Export as CSV").assertIsNotEnabled()
        assertThat(log).isEmpty()
    }
}
