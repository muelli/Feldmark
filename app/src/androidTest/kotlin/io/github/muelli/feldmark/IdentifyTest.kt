// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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

    private val proxmark = ReplayServer(Recording.load("1a6737804/hf-search-none"))
    private val session get() = (compose.activity.application as FeldmarkApplication).engine.session

    /** The session belongs to the app, so its state would reach the next test. */
    @After
    fun disconnect() {
        if (session.state.value.link != Link.NONE) session.disconnect()
        proxmark.close()
    }

    private fun waitUntilIdle() = compose.waitUntil(60_000) {
        session.state.value.let { it.link == Link.CONNECTED && !it.running }
    }

    @Test
    fun aSearchWithoutACardFindsNothing() {
        // Not the button: it asks for the notification permission, and that dialog would cover the app.
        session.connect(proxmark.address)
        waitUntilIdle()
        compose.onNodeWithText("Connected").assertIsDisplayed()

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
}
