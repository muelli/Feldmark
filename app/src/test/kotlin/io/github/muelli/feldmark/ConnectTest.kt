// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.Context
import android.os.Looper
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class ConnectTest {

    @get:Rule
    val compose = createComposeRule()

    private class FakePm5(private val answers: Boolean) : Pm5 {
        val addresses = mutableListOf<String>()
        override fun connect(address: String): Boolean {
            addresses += address
            return answers
        }
        override fun status() = listOf("[#] Memory", "[#]   BIGBUF_SIZE............. 42000")
    }

    private val preferences =
        RuntimeEnvironment.getApplication().getSharedPreferences("test", Context.MODE_PRIVATE)

    private fun show(pm5: Pm5) = compose.setContent {
        MaterialTheme { StartScreen(ConnectViewModel(pm5, preferences), onOpenLog = {}) }
    }

    private fun waitForText(text: String) = compose.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    @Before
    fun noSavedAddress() = preferences.edit().clear().commit().let { }

    @Test
    fun theStatusOfTheProxmarkIsShown() {
        val pm5 = FakePm5(answers = true)
        show(pm5)
        compose.onNodeWithText("Connect").assertIsNotEnabled()
        compose.onNodeWithText("Wi-Fi address of the Proxmark").performTextInput("192.168.43.17")
        compose.onNodeWithText("Connect").assertIsEnabled().performClick()
        waitForText("BIGBUF_SIZE")
        compose.onNodeWithText("Connected").assertIsDisplayed()
        assertThat(pm5.addresses).containsExactly("192.168.43.17")
        assertThat(ConnectViewModel(pm5, preferences).state.value.address).isEqualTo("192.168.43.17")
    }

    @Test
    fun aFailureSaysSoAndCanBeRetried() {
        show(FakePm5(answers = false))
        compose.onNodeWithText("Wi-Fi address of the Proxmark").performTextInput("192.168.43.17")
        compose.onNodeWithText("Connect").performClick()
        waitForText("Connection failed")
        compose.onNodeWithText("Connect").assertIsEnabled()
    }
}
