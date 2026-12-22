// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.engine.FakeHost
import kotlin.io.path.createTempDirectory
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class TerminalTest {

    @get:Rule
    val compose = createComposeRule()

    private val folder = createTempDirectory().toFile()
    private val host = FakeHost()
    private val line get() = compose.onNodeWithText("Command")
    private val history get() = folder.resolve("history.txt").readLines()

    @Before
    fun show() {
        host.connected()
        val preferences = RuntimeEnvironment.getApplication().getSharedPreferences("test", Context.MODE_PRIVATE)
        val connect = ConnectViewModel(host.session, preferences, { null }) { true }
        val terminal = testTerminal(host.session, folder)
        compose.setContent {
            MaterialTheme {
                StartScreen(
                    connect, IdentifyViewModel(host.session, testJournal()), testLibrary(session = host.session),
                    testSniff(host.session), terminal, testDevice(host.session), onOpenLog = {},
                )
            }
        }
        tap("Terminal")
    }

    @After
    fun clean() { folder.deleteRecursively() }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    private fun run(command: String, vararg output: String) {
        line.performTextInput(command)
        tap("Run")
        output.forEach { host.engine.ui.onLine(host.engine.lastId, it) }
        host.engine.finish()
        compose.waitForIdle()
    }

    @Test
    fun aCommandFromTaps() {
        line.performTextInput("hf mf rd")
        tap("rdbl")
        line.assertTextContains("hf mf rdbl ")
        compose.onNodeWithText("Read MIFARE Classic block").assertIsDisplayed()
        tap("--blk <dec>")
        // The cursor is at the end.
        line.performTextInput("0")
        tap("Run")
        assertThat(host.engine.calls.last()).isEqualTo("hf mf rdbl --blk 0")
        line.assertIsNotEnabled()
        assertThat(history).containsExactly("hf mf rdbl --blk 0")
    }

    @Test
    fun theConsoleKeepsEarlierCommands() {
        run("hw version", "one")
        run("hw tune", "two")
        for (text in listOf("pm5 --> hw version", "one", "pm5 --> hw tune", "two")) compose.onNodeWithText(text).assertIsDisplayed()
        line.performTextInput("clear")
        tap("Run")
        compose.onNodeWithText("one").assertDoesNotExist()
        assertThat(host.engine.calls.last()).isEqualTo("hw tune")
    }

    @Test
    fun theHistoryCanBeSearchedAndCleared() {
        run("hw version")
        run("lf em 410x reader")
        line.performTextInput("410")
        compose.onNodeWithContentDescription("History").performClick()
        compose.onNodeWithText("hw version").assertDoesNotExist()
        tap("lf em 410x reader")
        line.assertTextContains("lf em 410x reader")
        compose.onNodeWithContentDescription("History").performClick()
        tap("Clear history")
        assertThat(history).isEmpty()
    }

    @Test
    fun theKeysOfAKeyboard() {
        run("hw version")
        run("hw tune")
        line.performTextInput("lf t55xx det")
        line.performKeyInput { pressKey(Key.DirectionUp) }
        line.assertTextContains("hw tune")
        line.performKeyInput { repeat(3) { pressKey(Key.DirectionUp) } }
        line.assertTextContains("hw version")
        line.performKeyInput { repeat(3) { pressKey(Key.DirectionDown) } }
        line.assertTextContains("lf t55xx det")
        line.performKeyInput { pressKey(Key.Tab) }
        line.assertTextContains("lf t55xx detect ")
    }

    @Test
    fun aSnippetCanBeKeptAndRemoved() {
        tap("hf search")
        line.assertTextContains("hf search")
        compose.onNodeWithContentDescription("Remove from the snippets").performClick()
        line.performTextInput(" -v")
        compose.onNodeWithContentDescription("Keep as a snippet").performClick()
        val snippets = folder.resolve("snippets.txt").readLines()
        assertThat(snippets.first()).isEqualTo("hf search -v")
        assertThat(snippets).doesNotContain("hf search")
        assertThat(snippets).contains("lf search")
    }
}
