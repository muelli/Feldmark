// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.engine.Link
import io.github.muelli.feldmark.replay.Recording
import io.github.muelli.feldmark.replay.ReplayServer
import org.junit.After
import org.junit.Rule
import org.junit.Test

/** From the address to the result, with the real client and a recorded Proxmark. */
class IdentifyTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private lateinit var proxmark: ReplayServer
    private val session get() = (compose.activity.application as FeldmarkApplication).engine.session

    /** The session belongs to the app, so its state would reach the next test. */
    @After
    fun disconnect() {
        if (session.state.value.link != Link.NONE) session.disconnect()
        proxmark.close()
    }

    /** Not over the button: it asks for the notification permission, and that dialog would cover the app. */
    private fun connect(recording: String) {
        proxmark = ReplayServer(Recording.load("1a6737804/$recording"))
        session.connect(proxmark.address)
        waitUntilIdle()
        compose.onNodeWithText("Connected").assertIsDisplayed()
    }

    private fun waitUntilIdle() = compose.waitUntil(60_000) {
        session.state.value.let { it.link == Link.CONNECTED && !it.running }
    }

    @Test
    fun aSearchWithoutACardFindsNothing() {
        connect("hf-search-none")
        compose.onNodeWithText("Commands").performClick()

        // Twice, because the replay has to start again.
        repeat(2) {
            compose.onNodeWithText("Command").performTextReplacement("hf search")
            compose.onNodeWithText("Run").performClick()
            compose.waitUntil(60_000) { session.state.value.lines.any { "No known/supported 13.56 MHz tags found" in it } }
            waitUntilIdle()
            compose.onNode(hasText("No known/supported 13.56 MHz tags found", substring = true)).assertIsDisplayed()
        }
        assertThat(proxmark.unknown).isEmpty()
        assertThat(proxmark.similar).isEmpty()
    }

    @Test
    fun oneTapNamesTheCardsOnBothFrequencies() {
        connect("identify-two-cards")
        compose.onNodeWithText("Identify").performClick()
        compose.waitUntil(120_000) { compose.onAllNodes(hasText("Found")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("ISO 15693").assertIsDisplayed()
        compose.onNodeWithText("E0 04 01 50 12 34 56 78").assertIsDisplayed()
        compose.onNodeWithText("112 bytes", substring = true).assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("0102030405"))
        compose.onNodeWithText("EM410x").assertIsDisplayed()
        assertThat(proxmark.unknown).isEmpty()
        assertThat(proxmark.similar).isEmpty()

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("E0 04 01 50 12 34 56 78"))
        compose.onAllNodes(hasText("Save card")).onFirst().performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Import dump")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Delete card").performClick()
        compose.onNodeWithText("Delete for good").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Library")).fetchSemanticsNodes().isNotEmpty() }
    }
}
