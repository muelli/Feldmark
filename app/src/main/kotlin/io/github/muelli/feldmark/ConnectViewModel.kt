// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import io.github.muelli.feldmark.engine.EngineSession
import io.github.muelli.feldmark.engine.EngineState
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.pm3.Pm3Client
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ConnectViewModel(private val session: EngineSession, private val preferences: SharedPreferences) : ViewModel() {
    val engine: StateFlow<EngineState> = session.state

    private val _address = MutableStateFlow(preferences.getString(ADDRESS, "").orEmpty())
    val address: StateFlow<String> = _address.asStateFlow()

    private val _command = MutableStateFlow("")
    val command: StateFlow<String> = _command.asStateFlow()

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

    private companion object {
        const val TAG = "ConnectViewModel"
        const val ADDRESS = "wifi-address"
    }
}
