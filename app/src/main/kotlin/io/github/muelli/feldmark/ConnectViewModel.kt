// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.pm3.Pm3Client
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Link { NONE, CONNECTING, CONNECTED, FAILED }

data class ConnectState(
    val address: String = "",
    val link: Link = Link.NONE,
    /** The output of `hw status`. */
    val status: List<String> = emptyList(),
) {
    val canConnect get() = link != Link.CONNECTING && Pm3Client.isAddress(address)
}

/** What the start screen needs from the client. Blocks; false or null means failed. */
interface Pm5 {
    fun connect(address: String): Boolean
    fun status(): List<String>?
}

class ClientPm5(private val client: Pm3Client) : Pm5 {
    override fun connect(address: String): Boolean = client.connect(address).get()
    override fun status(): List<String>? = client.execute("hw status").get().takeIf { it.succeeded }?.lines
}

class ConnectViewModel(private val pm5: Pm5, private val preferences: SharedPreferences) : ViewModel() {
    private val _state = MutableStateFlow(ConnectState(address = preferences.getString(ADDRESS, "").orEmpty()))
    val state: StateFlow<ConnectState> = _state.asStateFlow()

    fun setAddress(address: String) = _state.update { it.copy(address = address.trim()) }

    fun connect() {
        val address = _state.value.address
        if (!_state.value.canConnect) return
        Log.info(TAG) { "connect to $address" }
        preferences.edit { putString(ADDRESS, address) }
        _state.update { it.copy(link = Link.CONNECTING, status = emptyList()) }
        viewModelScope.launch {
            val status = withContext(Dispatchers.IO) {
                try {
                    if (pm5.connect(address)) pm5.status() else null
                } catch (e: Exception) {
                    Log.error(TAG, e) { "the client failed" }
                    null
                }
            }
            _state.update {
                if (status == null) it.copy(link = Link.FAILED) else it.copy(link = Link.CONNECTED, status = status)
            }
            Log.trace(TAG) { "state: ${_state.value.link}" }
        }
    }

    private companion object {
        const val TAG = "ConnectViewModel"
        const val ADDRESS = "wifi-address"
    }
}
