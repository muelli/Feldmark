// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.engine.FakeHost
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class IdentifyScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val host = FakeHost()
    private val noHf = "[!] No known/supported 13.56 MHz tags found"
    private val noLf = "[-] No known 125/134 kHz tags found!"
    private val classic = arrayOf(
        "[+]  UID: 9A 3B 5C 7D   ( ONUID, re-used )", "[+] ATQA: 00 04", "[+]  SAK: 08 [2]", "[+] Possible types:",
        "[+]    MIFARE Classic 1K", "[+] Magic capabilities... Gen 4 GTU", "[+] Prng detection..... weak",
        "", "[+] Valid ISO 14443-A tag found",
    )

    @Before
    fun show() {
        host.connected()
        val preferences = RuntimeEnvironment.getApplication().getSharedPreferences("test", Context.MODE_PRIVATE)
        val connect = ConnectViewModel(host.session, preferences, { null }) { true }
        val identify = IdentifyViewModel(host.session, testJournal())
        compose.setContent { MaterialTheme { StartScreen(connect, identify, testLibrary(), testSniff(host.session), testTerminal(host.session), testDevice(host.session), onOpenLog = {}) } }
    }

    private fun answer(command: String, vararg lines: String) {
        compose.waitForIdle()
        assertThat(host.engine.calls.last()).isEqualTo(command)
        lines.forEach { host.engine.ui.onLine(host.engine.lastId, it) }
        host.engine.finish()
        compose.waitForIdle()
    }

    private fun identify() = compose.onNodeWithText("Identify").performClick()

    @Test
    fun oneTapSearchesBothFrequencies() {
        identify()
        compose.onNodeWithText("Searching at 13.56 MHz").assertIsDisplayed()
        answer("hf search", *classic)
        compose.onNodeWithText("9A 3B 5C 7D").assertIsDisplayed()
        compose.onNodeWithText("Reading details").assertIsDisplayed()
        answer("hf mf ginfo", "[=] ............02.. GTU mode disabled")
        compose.onNodeWithText("Searching at 125 kHz").assertIsDisplayed()
        answer("lf search", "[=] Checking for known tags...", "[+] EM 410x ID 0102030405", "[+] Valid EM410x ID found!")

        compose.onNodeWithText("Found").assertIsDisplayed()
        compose.onNodeWithText("MIFARE Classic 1K").assertIsDisplayed()
        compose.onNodeWithText("Magic card: Gen 4 GTU").assertIsDisplayed()
        compose.onNodeWithText("disabled", substring = true).assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("0102030405"))
        compose.onNodeWithText("0102030405").assertIsDisplayed()
    }

    @Test
    fun aCardOffersTheDetailsOfItsFamily() {
        identify()
        answer("hf search", *classic.filterNot { "Magic" in it }.toTypedArray())
        answer("lf search", noLf)
        compose.onNodeWithText("Read all details").performClick()
        answer("hf mf info", "[=] --- Keys Information")
        compose.onNodeWithText("Keys Information", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Scan").performClick()
        compose.onNodeWithText("MIFARE Classic 1K").assertIsDisplayed()
    }

    @Test
    fun aFoundCardCanBeSaved() {
        identify()
        answer("hf search", *classic.filterNot { "Magic" in it }.toTypedArray())
        compose.onNodeWithText("Save card").performClick()
        compose.onNodeWithText("Import dump").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        // The search went on meanwhile.
        answer("lf search", noLf)
        compose.onNodeWithText("Open saved card").assertIsDisplayed()
    }

    @Test
    fun withoutACardItSaysSo() {
        identify()
        answer("hf search", noHf)
        answer("lf search", noLf)
        compose.onNodeWithText("No tag found", substring = true).assertIsDisplayed()
        identify()
        assertThat(host.engine.calls.last()).isEqualTo("hf search")
    }

    @Test
    fun aFailedSearchIsNotAnAbsentCard() {
        identify()
        answer("hf search", "[!!] Communicating with Proxmark3 device failed")
        answer("lf search", noLf)
        compose.onNodeWithText("The search did not finish", substring = true).assertIsDisplayed()
    }

    @Test
    fun stopEndsTheWholeSearchAndKeepsWhatWasFound() {
        identify()
        answer("hf search", *classic.filterNot { "Magic" in it }.toTypedArray())
        compose.onNodeWithText("Stop").performClick()
        assertThat(host.engine.calls.last()).isEqualTo("abort")
        host.engine.finish(code = -5)
        compose.onNodeWithText("Stopped. There may be more tags.").assertIsDisplayed()
        compose.onNodeWithText("MIFARE Classic 1K").assertIsDisplayed()
        assertThat(host.engine.calls.last()).isEqualTo("abort")
        compose.onNodeWithText("Identify").assertIsDisplayed()
    }

    @Test
    fun aCrashOfTheEngineEndsTheSearch() {
        identify()
        host.die()
        host.engine.finish()
        compose.onNodeWithText("The search did not finish", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Identify").assertIsDisplayed()
    }
}
