// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.muelli.feldmark.engine.EngineSession
import io.github.muelli.feldmark.engine.Link
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.parser.BluetoothSettings
import io.github.muelli.feldmark.parser.DeviceOutput
import io.github.muelli.feldmark.parser.WifiLink
import io.github.muelli.feldmark.parser.WifiSettings
import io.github.muelli.feldmark.store.Action
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant

enum class DeviceMessage { SAVED, FAILED, NO_ADDRESS, RESTARTS }

/** What is null, the Proxmark has not said. [asked]: it is or was asked during this connection. */
data class DeviceState(
    val asked: Boolean = false,
    val battery: String? = null,
    val firmware: String? = null,
    val module: String? = null,
    /** When it was asked for these three. */
    val readAt: Instant? = null,
    val bluetooth: BluetoothSettings? = null,
    val wifi: WifiSettings? = null,
    val idle: Int? = null,
    val message: DeviceMessage? = null,
)

/** The settings of the connected Proxmark. [offerAddress] hears the address that it gets in a Wi-Fi network. */
class DeviceViewModel(
    private val session: EngineSession,
    private val io: CoroutineDispatcher,
    private val offerAddress: (String) -> Unit,
    private val clock: () -> Instant = Instant::now,
) : ViewModel() {
    private val _state = MutableStateFlow(DeviceState())
    val state: StateFlow<DeviceState> = _state.asStateFlow()
    private var job: Job? = null

    init {
        viewModelScope.launch(io) {
            session.state.map { it.link == Link.CONNECTED }.distinctUntilChanged().collect { connected ->
                // The next one may be another Proxmark. The message is about the reason, so it stays.
                if (!connected) _state.update { DeviceState(message = it.message) }
            }
        }
    }

    /** Asks for everything, once in each connection. */
    fun load() {
        if (!_state.value.asked) refresh()
    }

    fun refresh() = act {
        _state.update { it.copy(asked = true) }
        ask(DeviceOutput.STATUS) { lines -> copy(battery = DeviceOutput.battery(lines), module = DeviceOutput.module(lines), readAt = clock()) } &&
            ask(DeviceOutput.VERSION) { copy(firmware = DeviceOutput.firmware(it)) } &&
            ask(DeviceOutput.BLUETOOTH) { copy(bluetooth = DeviceOutput.bluetooth(it)) } &&
            ask(DeviceOutput.WIFI) { copy(wifi = DeviceOutput.wifi(it)) } &&
            ask(DeviceOutput.IDLE) { copy(idle = DeviceOutput.idle(it)) }
    }

    /** Over Bluetooth, this ends the connection. */
    fun requirePairing(passkey: String) {
        require(ConnectViewModel.isPasskey(passkey))
        change("pm5 bwm ble pairing --on -k $passkey") { copy(bluetooth = DeviceOutput.bluetooth(it) ?: bluetooth) }
    }

    fun forgetPaired() = change(DeviceOutput.FORGET_PAIRED) { copy(bluetooth = DeviceOutput.bluetooth(it) ?: bluetooth) }

    /** The Proxmark restarts, which ends every connection. */
    fun rename(name: String) {
        val command = DeviceOutput.setName(name) ?: return
        act { say(if (run(command) == null) DeviceMessage.FAILED else DeviceMessage.RESTARTS) }
    }

    fun joinWifi(ssid: String, password: String) {
        val command = DeviceOutput.joinWifi(ssid, password) ?: return
        act {
            val wifi = run(command, evenFailed = true)?.let(DeviceOutput::wifi)
            val address = wifi?.address
            if (wifi != null) _state.update { it.copy(wifi = wifi) }
            if (address != null) offerAddress(address)
            say(
                when {
                    address != null -> DeviceMessage.SAVED
                    wifi?.link == WifiLink.NO_ADDRESS || wifi?.link == WifiLink.CONNECTING -> DeviceMessage.NO_ADDRESS
                    else -> DeviceMessage.FAILED
                },
            )
        }
    }

    fun leaveWifi() = change(DeviceOutput.WIFI_OFF) { copy(wifi = DeviceOutput.wifi(it) ?: wifi) }

    fun setIdle(seconds: Int) = change(DeviceOutput.setIdle(seconds)) { copy(idle = DeviceOutput.idle(it) ?: idle) }

    fun messageShown() = _state.update { it.copy(message = null) }

    private fun say(message: DeviceMessage) = _state.update { it.copy(message = message) }

    private fun change(command: String, read: DeviceState.(List<String>) -> DeviceState) = act {
        val lines = run(command)
        if (lines != null) _state.update { it.read(lines) }
        say(if (lines == null) DeviceMessage.FAILED else DeviceMessage.SAVED)
    }

    private fun act(what: suspend () -> Unit) {
        if (job?.isActive == true) {
            Log.debug(TAG) { "ignored: the one before has not ended" }
            return
        }
        job = viewModelScope.launch(io + Deed(Action.DEVICE)) { what() }
    }

    /** False if there is no point in asking for more. */
    private suspend fun ask(command: String, read: DeviceState.(List<String>) -> DeviceState): Boolean {
        val result = session.run(command) ?: return false
        _state.update { it.read(result.lines) }
        return !result.stopped
    }

    /** Null if it failed. A command that ends the connection has not failed. */
    private suspend fun run(command: String, evenFailed: Boolean = false): List<String>? {
        val result = session.run(command)
        // Not the command itself: it can have a password.
        Log.debug(TAG) { "change ended: ${result?.code}, stopped: ${result?.stopped}" }
        return result?.takeIf { (it.code == 0 || evenFailed) && !it.stopped }?.lines
    }

    private companion object {
        const val TAG = "DeviceViewModel"
    }
}
