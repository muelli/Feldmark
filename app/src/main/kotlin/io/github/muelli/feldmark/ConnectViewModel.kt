// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import io.github.muelli.feldmark.engine.EngineService
import io.github.muelli.feldmark.engine.EngineSession
import io.github.muelli.feldmark.engine.EngineState
import io.github.muelli.feldmark.engine.Link
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.pm3.Pm3Client
import io.github.muelli.feldmark.transport.FoundProxmark
import io.github.muelli.feldmark.transport.ProxmarkScanner
import java.io.Closeable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class ConnectViewModel(
    private val session: EngineSession,
    private val preferences: SharedPreferences,
    private val scanner: ProxmarkScanner,
    private val isPaired: (address: String) -> Boolean,
) : ViewModel() {
    val engine: StateFlow<EngineState> = session.state

    private val _address = MutableStateFlow(preferences.getString(ADDRESS, "").orEmpty())
    val address: StateFlow<String> = _address.asStateFlow()

    private val _command = MutableStateFlow("")
    val command: StateFlow<String> = _command.asStateFlow()

    /** The Proxmarks in range while a search runs, otherwise null. */
    private val _found = MutableStateFlow<List<FoundProxmark>?>(null)
    val found: StateFlow<List<FoundProxmark>?> = _found.asStateFlow()
    private var search: Closeable? = null

    /** False if Bluetooth is off. */
    fun search(): Boolean {
        endSearch()
        _found.value = emptyList()
        search = scanner.start { proxmark ->
            // A device repeats its message, first perhaps without the name.
            _found.update { list ->
                when {
                    list == null -> null
                    list.none { it.address == proxmark.address } -> list + proxmark
                    proxmark.name.isEmpty() -> list
                    else -> list.map { if (it.address == proxmark.address) proxmark else it }
                }
            }
        }
        if (search == null) _found.value = null
        return search != null
    }

    fun endSearch() {
        search?.close()
        search = null
        _found.value = null
    }

    fun connect(proxmark: FoundProxmark) {
        endSearch()
        session.connect(EngineService.bluetooth(proxmark.address))
    }

    /** Whether a Proxmark is on the USB port. */
    private val _usb = MutableStateFlow(false)
    val usb: StateFlow<Boolean> = _usb.asStateFlow()

    fun setUsb(attached: Boolean) {
        _usb.value = attached
    }

    /** Does nothing during a connection. */
    fun connectUsb() {
        if (engine.value.link in listOf(Link.CONNECTED, Link.CONNECTING, Link.RECONNECTING)) return
        endSearch()
        session.connect(EngineService.USB)
    }

    /** Whether anyone in range could use the connected Proxmark as well. */
    fun isOpenToAll(): Boolean = EngineService.bluetoothAddress(engine.value.address)?.let { !isPaired(it) } ?: false

    fun requirePairing(passkey: String) {
        require(isPasskey(passkey))
        session.execute("pm5 bwm ble pairing --on -k $passkey")
    }

    override fun onCleared() = endSearch()

    fun setAddress(address: String) {
        _address.value = address.trim()
    }

    fun setCommand(command: String) {
        _command.value = command
    }

    fun connect() {
        val address = _address.value
        if (!Pm3Client.isAddress(address)) return
        Log.info(TAG) { "connect to $address" }
        preferences.edit { putString(ADDRESS, address) }
        session.connect(address)
    }

    fun run() {
        val command = _command.value.trim()
        if (command.isNotEmpty()) session.execute(command)
    }

    fun stop() = session.stop()

    fun disconnect() = session.disconnect()

    companion object {
        fun isPasskey(text: String) = text.length == 6 && text.all { it in '0'..'9' } && text != FACTORY_PASSKEY

        private const val TAG = "ConnectViewModel"
        private const val ADDRESS = "wifi-address"
        private const val FACTORY_PASSKEY = "123456"
    }
}
