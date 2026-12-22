// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.store.Engagement
import io.github.muelli.feldmark.store.EngagementFormat
import io.github.muelli.feldmark.store.EngagementLog
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EngagementState(
    /** The newest first. */
    val entries: List<Engagement> = emptyList(),
    val loading: Boolean = true,
    val export: ExportResult? = null,
)

class EngagementViewModel(
    private val log: EngagementLog,
    private val files: UserFiles,
    private val io: CoroutineDispatcher,
) : ViewModel() {
    private val _state = MutableStateFlow(EngagementState())
    val state: StateFlow<EngagementState> = _state.asStateFlow()

    fun refresh() = work("read") {
        val entries = log.list().asReversed()
        _state.update { it.copy(entries = entries, loading = false) }
    }

    fun delete() = work("delete") {
        log.delete()
        _state.update { it.copy(entries = emptyList()) }
    }

    fun export(target: Uri, format: EngagementFormat, redact: Boolean) {
        Log.info(TAG) { "export as $format, redact=$redact" }
        viewModelScope.launch(io) {
            val result = try {
                files.write(target, format.export(log.list(), redact))
                ExportResult.DONE
            } catch (e: Exception) {
                // Any document provider may be behind the address, with any exception.
                Log.error(TAG, e) { "export failed" }
                ExportResult.FAILED
            }
            _state.update { it.copy(export = result) }
        }
    }

    fun exportShown() = _state.update { it.copy(export = null) }

    private fun work(name: String, what: () -> Unit) {
        viewModelScope.launch(io) {
            try {
                what()
            } catch (e: IOException) {
                Log.error(TAG, e) { "$name failed" }
                _state.update { it.copy(loading = false) }
            }
        }
    }

    private companion object {
        const val TAG = "EngagementViewModel"
    }
}
