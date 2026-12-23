// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.engine.FakeHost
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class DeviceScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val host = FakeHost()
    private var now = at(14, 5)

    private fun at(hour: Int, minute: Int) = LocalDateTime.of(2026, 12, 23, hour, minute).atZone(ZoneId.systemDefault()).toInstant()
    private val connect = ConnectViewModel(
        host.session, RuntimeEnvironment.getApplication().getSharedPreferences("test", Context.MODE_PRIVATE), { null },
    ) { true }

    private fun show() {
        val device = testDevice(host.session, { now }, connect::setAddress)
        compose.setContent {
            MaterialTheme {
                StartScreen(
                    connect, IdentifyViewModel(host.session, testJournal()), testLibrary(session = host.session),
                    testSniff(host.session), testTerminal(host.session), device, onOpenLog = {},
                )
            }
        }
        compose.onNodeWithText("Device").performClick()
        compose.waitForIdle()
    }

    private fun answer(command: String, vararg lines: String, code: Int = 0, connected: Boolean = true) {
        compose.waitForIdle()
        assertThat(host.engine.calls.last()).isEqualTo(command)
        lines.forEach { host.engine.ui.onLine(host.engine.lastId, it) }
        host.engine.finish(code = code, connected = connected)
        compose.waitForIdle()
    }

    private fun answerAll(pairing: String = "not required") {
        answer("hw status", "[#]   Charge.............. 80 %  3.98 V", "[#]   Firmware............ V5 on ESP32-C2, link 1.5 Mbps")
        answer("hw version", "  OS......... Iceman/master/v4")
        answer(
            "pm5 bwm ble status", "[=] BLE................. on, client connected", "[=] Name................ Proxmark5",
            "[=] Pairing............. $pairing", "[=] Bonded devices...... 2",
        )
        answer("pm5 bwm wifi status", "[+] WiFi................ off (BLE only)")
        answer("pm5 bwm idle", "[=] Idle timeout........ 120 s on battery")
    }

    private fun scrollTo(text: String) = compose.onNodeWithText(text).also {
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(text))
    }

    @Test
    fun everythingIsReadOnceInAConnection() {
        host.connected()
        show()
        compose.onNodeWithText("Read again").assertIsNotEnabled()
        answerAll()
        for (text in listOf("80 %, 3.98 V", "Iceman/master/v4", "V5 on ESP32-C2")) compose.onNodeWithText(text).assertIsDisplayed()
        scrollTo("Anyone nearby can use this Proxmark. Set a passkey.").assertIsDisplayed()
        scrollTo("Wi-Fi is off.").assertIsDisplayed()
        // Not one of the app's own choices.
        scrollTo("2 min").assertIsSelected()
        val calls = host.engine.calls.size
        compose.onNodeWithText("Terminal").performClick()
        compose.onNodeWithText("Device").performClick()
        compose.waitForIdle()
        assertThat(host.engine.calls).hasSize(calls)
        compose.onNodeWithText("Disconnect").performClick()
        compose.onNodeWithText("80 %, 3.98 V").assertDoesNotExist()
        compose.onNodeWithText("View log").assertIsDisplayed()
    }

    /** The values stay while something else runs, which can be long. */
    @Test
    fun theTimeOfTheReadingIsShown() {
        host.connected()
        show()
        compose.onNodeWithText("Read at", substring = true).assertDoesNotExist()
        answerAll()
        scrollTo("Read at 2:05\u202FPM.").assertIsDisplayed()
        now = at(15, 40)
        host.session.execute("hf mf sim")
        compose.waitForIdle()
        scrollTo("Read at 2:05\u202FPM.").assertIsDisplayed()
        host.engine.finish()
        scrollTo("Read again").performClick()
        answerAll()
        scrollTo("Read at 3:40\u202FPM.").assertIsDisplayed()
    }

    @Test
    fun anOldFirmwareIsNamedWhereItMatters() {
        host.session.connect("192.168.43.17")
        host.engine.finish()
        show()
        answer(
            "hw version", " [ Client ]", "  Iceman/master/1a6737804 2026-12-22 05:56:05 0123abcde",
            "  OS......... Iceman/master/v4 2026-12-05 10:38:03 98765fedc",
            "[!] ARM firmware does not match the source at the time the client was compiled",
        )
        val old = "The firmware of this Proxmark is older than Feldmark expects. Some functions can be slow or fail."
        compose.onNodeWithText(old).assertIsDisplayed()
        compose.onNodeWithText("Scan").performClick()
        compose.onNodeWithText(old).assertIsDisplayed()
    }

    @Test
    fun aStopEndsTheReading() {
        host.connected()
        show()
        compose.onNodeWithText("Stop").performClick()
        host.engine.finish(code = -5)
        compose.waitForIdle()
        assertThat(host.engine.calls.last()).isEqualTo("abort")
        compose.onNodeWithText("Read again").assertIsEnabled()
    }

    @Test
    fun joiningANetworkOffersItsAddress() {
        host.connected("ble:58:2A:BD:34:F1:82")
        show()
        answerAll()
        scrollTo("Join a network").performClick()
        compose.onNodeWithText("Join").assertIsNotEnabled()
        compose.onNodeWithText("Network name").performTextInput("My phone")
        compose.onNodeWithText("Password").performTextInput("a secret")
        compose.onNodeWithText("Join").performClick()
        answer("pm5 bwm wifi on --ssid \"My phone\" --pwd \"a secret\"", "[+] WiFi................ connected, IP 192.168.43.99")
        assertThat(connect.address.value).isEqualTo("192.168.43.99")
        scrollTo("Connected with address 192.168.43.99").assertIsDisplayed()
        // The connection is over Bluetooth, so no question.
        scrollTo("Turn off Wi-Fi").performClick()
        answer("pm5 bwm wifi off", "[+] WiFi................ off, back to BLE only")
        scrollTo("Wi-Fi is off.").assertIsDisplayed()
    }

    @Test
    fun aNetworkWithoutAnAddressYet() {
        host.connected()
        val device = testDevice(host.session)
        device.joinWifi("a", "")
        host.engine.ui.onLine(host.engine.lastId, "[+] WiFi................ associated, waiting for a DHCP lease")
        host.engine.finish(code = -98)
        assertThat(device.state.value.message).isEqualTo(DeviceMessage.NO_ADDRESS)
    }

    @Test
    fun aNewNameRestartsTheProxmark() {
        host.connected()
        show()
        answerAll()
        scrollTo("Change name").performClick()
        compose.onNodeWithText("New name").performTextReplacement("Field 1")
        compose.onNodeWithText("Rename and restart").performClick()
        answer("pm5 bwm name --set \"Field 1\"", connected = false)
        compose.onNodeWithText("The Proxmark restarts. Connect again in a few seconds.").assertIsDisplayed()
    }

    @Test
    fun forgettingAsksFirst() {
        host.connected()
        show()
        answerAll("required, passkey 123456 ( default )")
        scrollTo("Pairing needs the factory passkey, which everybody knows. Set your own.").assertIsDisplayed()
        scrollTo("Forget paired devices").performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertThat(host.engine.calls.last()).isEqualTo("pm5 bwm idle")
        compose.onNodeWithText("Forget paired devices").performClick()
        compose.onNodeWithText("Forget all").performClick()
        answer("pm5 bwm ble forget --all", "[=] BLE................. on", "[=] Bonded devices...... 0")
        compose.onNodeWithText("Forget paired devices").assertDoesNotExist()
    }

    @Test
    fun aRefusedChangeSaysSo() {
        host.connected()
        show()
        answerAll()
        scrollTo("15 min").performClick()
        answer("pm5 bwm idle -t 900", "[-] failed to set auto power-off", code = -10)
        compose.onNodeWithText("The Proxmark did not accept this. The terminal shows why.").assertIsDisplayed()
        compose.onNodeWithText("2 min").assertIsSelected()
    }

    @Test
    fun withoutAConnectionOnlyTheAppHasSettings() {
        show()
        compose.onNodeWithText("View log").assertIsDisplayed()
        compose.onNodeWithText("Battery").assertDoesNotExist()
        compose.onNodeWithText("Connect").assertIsDisplayed()
    }
}
