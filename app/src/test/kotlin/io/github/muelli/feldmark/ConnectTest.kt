// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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
class ConnectTest {

    @get:Rule
    val compose = createComposeRule()

    private val host = FakeHost()
    private val preferences =
        RuntimeEnvironment.getApplication().getSharedPreferences("test", Context.MODE_PRIVATE)

    private fun show() = compose.setContent {
        MaterialTheme { StartScreen(ConnectViewModel(host.session, preferences), onOpenLog = {}) }
    }

    @Before
    fun noSavedAddress() = preferences.edit().clear().commit().let { }

    @Test
    fun theStatusOfTheProxmarkIsShown() {
        show()
        compose.onNodeWithText("Connect").assertIsNotEnabled()
        compose.onNodeWithText("Wi-Fi address of the Proxmark").performTextInput("192.168.43.17")
        compose.onNodeWithText("Connect").assertIsEnabled().performClick()
        host.engine.finish()
        host.engine.ui.onLine(host.engine.lastId, "[#]   BigBuf_size............. 381.5 KB")
        host.engine.finish()
        compose.onNodeWithText("BigBuf_size", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Connected").assertIsDisplayed()
        assertThat(ConnectViewModel(host.session, preferences).address.value).isEqualTo("192.168.43.17")
    }

    @Test
    fun aFailureSaysSoAndCanBeRetried() {
        show()
        compose.onNodeWithText("Wi-Fi address of the Proxmark").performTextInput("192.168.43.17")
        compose.onNodeWithText("Connect").performClick()
        host.engine.finish(connected = false)
        host.die()
        compose.onNodeWithText("Connection failed", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Connect").assertIsEnabled()
    }

    @Test
    fun aRunningCommandHasAStopButton() {
        host.connected()
        show()
        compose.onNodeWithText("Command").performTextInput("hf mf autopwn")
        compose.onNodeWithText("Run").performClick()
        assertThat(host.engine.calls.last()).isEqualTo("hf mf autopwn")
        compose.onNodeWithText("Stop").performClick()
        assertThat(host.engine.calls.last()).isEqualTo("abort")
        compose.onNodeWithText("Force stop").assertIsDisplayed()
        host.engine.finish(code = -5)
        compose.onNodeWithText("Run").assertIsEnabled()
        compose.onNodeWithText("Disconnect").performClick()
        compose.onNodeWithText("No Proxmark connected").assertIsDisplayed()
    }
}
