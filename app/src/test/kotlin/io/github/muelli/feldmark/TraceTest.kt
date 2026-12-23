// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.engine.FakeHost
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.log.LogLevel
import io.github.muelli.feldmark.log.LogSink
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.Tag
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the user does can be read from the log alone, but not what they type into a form. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class TraceTest {
    @get:Rule
    val compose = createComposeRule()

    private val host = FakeHost()
    private val entries = CopyOnWriteArrayList<String>()
    private val library = testLibrary(session = host.session)

    @Before
    fun record() = Log.install("ui", LogLevel.TRACE, listOf(LogSink { entries += "${it.tag}: ${it.message}" }))

    @After
    fun stop() = Log.install("ui", LogLevel.INFO, emptyList())

    private fun show() {
        val connect = ConnectViewModel(
            host.session, RuntimeEnvironment.getApplication().getSharedPreferences("test", Context.MODE_PRIVATE), { null },
        ) { true }
        compose.setContent {
            MaterialTheme {
                StartScreen(
                    connect, IdentifyViewModel(host.session, testJournal()), library,
                    testSniff(host.session), testTerminal(host.session), testDevice(host.session), onOpenLog = {},
                )
            }
        }
        compose.waitForIdle()
    }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    @Test
    fun tabsAndButtonsAreTraced() {
        show()
        assertThat(entries).contains("Navigation: tab SCAN")
        tap("Library")
        tap("Device")
        tap("View log")
        assertThat(entries).containsAtLeast("Navigation: tab LIBRARY", "Navigation: tab DEVICE", "Tap: View log").inOrder()
    }

    @Test
    fun whatIsIgnoredIsTraced() {
        host.connected()
        show()
        tap("Device")
        val calls = host.engine.calls.size
        // hw status is still running.
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Read again"))
        compose.onNodeWithText("Read again").assertIsDisplayed().performTouchInput { click() }
        assertThat(host.session.execute("hw tune")).isFalse()
        assertThat(host.engine.calls).hasSize(calls)
        assertThat(entries).contains("Tap: Read again (ignored, not enabled)")
        assertThat(entries).doesNotContain("Tap: Read again")
        assertThat(entries.filter { "ignored a command: link CONNECTED" in it }).hasSize(1)
        assertThat(entries.none { "hw tune" in it }).isTrue()
    }

    @Test
    fun aScrollIsNoTap() {
        host.connected()
        show()
        tap("Device")
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Read again"))
        compose.onNodeWithText("Read again").performTouchInput { swipeUp(startY = bottom - 1, endY = bottom - 1 - 3 * viewConfiguration.touchSlop) }
        compose.waitForIdle()
        assertThat(entries.none { "Read again" in it }).isTrue()
    }

    @Test
    fun aFormIsTracedWithoutWhatIsTyped() {
        host.connected()
        show()
        tap("Device")
        repeat(5) {
            host.engine.finish()
            compose.waitForIdle()
        }
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Join a network"))
        tap("Join a network")
        compose.onNodeWithText("Network name").performTextInput("My phone")
        compose.onNodeWithText("Password").performTextInput("a secret")
        tap("Cancel")
        assertThat(entries).containsAtLeast("Tap: Join a network", "Navigation: form WIFI", "Tap: Cancel", "Navigation: form null").inOrder()
        assertThat(entries.none { "secret" in it || "My phone" in it }).isTrue()
    }

    @Test
    fun cardsAndQuestionsAreTracedWithoutTheirIds() {
        library.save(Tag(Family.MIFARE_CLASSIC, "MIFARE Classic 1K", id = "9C 3F 21 07"))
        show()
        compose.onNodeWithText("Delete card").assertIsDisplayed()
        tap("Delete card")
        tap("Delete for good")
        assertThat(entries).containsAtLeast(
            "LibraryViewModel: open a card: MIFARE_CLASSIC", "Tap: Delete card", "Navigation: question Delete for good", "Tap: Delete for good",
            "LibraryViewModel: delete the card",
        ).inOrder()
        assertThat(entries.none { "9C" in it }).isTrue()
    }
}
