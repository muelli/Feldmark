// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test

/** Runs on an emulator: the installed app starts and draws its first screen. */
class StartTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun theAppStartsAndShowsTheStartScreen() {
        compose.onNodeWithText("No Proxmark connected").assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("No Proxmark connected").assertIsDisplayed()
    }
}
