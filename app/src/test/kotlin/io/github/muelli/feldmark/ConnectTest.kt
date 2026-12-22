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
import androidx.compose.ui.test.performTextReplacement
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.engine.FakeHost
import io.github.muelli.feldmark.transport.FoundProxmark
import io.github.muelli.feldmark.transport.ProxmarkScanner
import java.io.Closeable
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

    private var paired = false
    private var searching = false
    private lateinit var find: (FoundProxmark) -> Unit
    private val scanner = ProxmarkScanner { onFound ->
        searching = true
        find = onFound
        Closeable { searching = false }
    }

    private fun viewModel() = ConnectViewModel(host.session, preferences, scanner) { paired }

    private fun show(model: ConnectViewModel = viewModel()) = model.let {
        compose.setContent {
            MaterialTheme { StartScreen(model, IdentifyViewModel(host.session, testJournal()), testLibrary(), testSniff(host.session), testTerminal(host.session), testDevice(host.session), onOpenLog = {}, onSearch = { model.search() }, onUsb = model::connectUsb) }
        }
    }

    private fun openCommands() = compose.onNodeWithText("Terminal").performClick()

    /** The Device tab reads the settings as soon as it opens. */
    private fun openDevice() {
        compose.onNodeWithText("Device").performClick()
        compose.waitForIdle()
        while (host.session.state.value.running) {
            host.engine.finish()
            compose.waitForIdle()
        }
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
        openCommands()
        compose.onNodeWithText("BigBuf_size", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Connected").assertIsDisplayed()
        assertThat(viewModel().address.value).isEqualTo("192.168.43.17")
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
    fun aProxmarkInRangeIsOneTapAway() {
        show()
        compose.onNodeWithText("Search over Bluetooth").performClick()
        compose.onNodeWithText("Searching for Proxmarks nearby").assertIsDisplayed()
        find(FoundProxmark("58:2A:BD:34:F1:82", ""))
        compose.onNodeWithText("58:2A:BD:34:F1:82").assertIsDisplayed()
        find(FoundProxmark("58:2A:BD:34:F1:82", "Proxmark5"))
        find(FoundProxmark("58:2A:BD:34:F1:82", ""))
        compose.onNodeWithText("Proxmark5").performClick()
        assertThat(host.engine.calls).containsExactly("connect ble:58:2A:BD:34:F1:82")
        assertThat(searching).isFalse()
        compose.onNodeWithText("Connecting").assertIsDisplayed()
    }

    @Test
    fun aSearchCanBeCancelled() {
        show()
        compose.onNodeWithText("Search over Bluetooth").performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertThat(searching).isFalse()
        compose.onNodeWithText("Search over Bluetooth").assertIsDisplayed()
    }

    @Test
    fun anOpenProxmarkAsksForAPasskey() {
        host.connected("ble:58:2A:BD:34:F1:82")
        show()
        compose.onNodeWithText("Anyone nearby can use this Proxmark. Set a passkey.").assertIsDisplayed()
        compose.onNodeWithText("Set passkey").performClick()
        openDevice()
        compose.onNodeWithText("Passkey").performTextInput("123456")
        compose.onNodeWithText("Require passkey").assertIsNotEnabled()
        compose.onNodeWithText("Passkey").performTextReplacement("482913")
        compose.onNodeWithText("Require passkey").performClick()
        assertThat(host.engine.calls.last()).isEqualTo("pm5 bwm ble pairing --on -k 482913")
    }

    @Test
    fun aPairedProxmarkShowsNoWarning() {
        paired = true
        host.connected("ble:58:2A:BD:34:F1:82")
        show()
        compose.onNodeWithText("Anyone nearby", substring = true).assertDoesNotExist()
    }

    @Test
    fun overWiFiThereIsNoWarning() {
        host.connected()
        show()
        compose.onNodeWithText("Set passkey").assertDoesNotExist()
    }

    @Test
    fun aProxmarkOnTheUsbPortIsOfferedWhileItIsPluggedIn() {
        val model = viewModel()
        show(model)
        compose.onNodeWithText("Connect over USB").assertDoesNotExist()
        model.setUsb(true)
        compose.onNodeWithText("Connect over USB").performClick()
        assertThat(host.engine.calls).containsExactly("connect usb:")
        host.engine.finish(connected = false)
        host.die()
        model.setUsb(false)
        compose.onNodeWithText("Connect over USB").assertDoesNotExist()
    }

    @Test
    fun pluggingInDoesNotDisturbAConnection() {
        host.connected()
        val calls = host.engine.calls.size
        viewModel().connectUsb()
        assertThat(host.engine.calls).hasSize(calls)
    }

    @Test
    fun aRunningCommandHasAStopButton() {
        host.connected()
        show()
        openCommands()
        compose.onNodeWithText("Command").performTextInput("hf mf autopwn")
        compose.onNodeWithText("Run").performClick()
        assertThat(host.engine.calls.last()).isEqualTo("hf mf autopwn")
        compose.onNodeWithText("Stop").performClick()
        assertThat(host.engine.calls.last()).isEqualTo("abort")
        compose.onNodeWithText("Force stop").assertIsDisplayed()
        host.engine.finish(code = -5)
        compose.onNodeWithText("Run").assertIsDisplayed()
        compose.onNodeWithText("Command").assertIsEnabled()
        openDevice()
        compose.onNodeWithText("Disconnect").performClick()
        compose.onNodeWithText("No Proxmark connected").assertIsDisplayed()
    }
}
