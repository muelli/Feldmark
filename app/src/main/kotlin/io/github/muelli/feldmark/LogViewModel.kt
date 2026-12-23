// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.log.LogEntry
import io.github.muelli.feldmark.log.LogExport
import io.github.muelli.feldmark.log.LogFiles
import io.github.muelli.feldmark.log.LogLevel
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LogState(
    val entries: List<LogEntry> = emptyList(),
    val loading: Boolean = true,
    /** Entries below this level are hidden, but still recorded. */
    val minLevel: LogLevel = LogLevel.TRACE,
    val query: String = "",
    val recordsTrace: Boolean = false,
    val export: ExportResult? = null,
)

enum class ExportResult { DONE, FAILED }

class LogViewModel(application: Application) : AndroidViewModel(application) {
    private val storage = LogStorage(application)
    private val _state = MutableStateFlow(LogState(recordsTrace = storage.level == LogLevel.TRACE))
    val state: StateFlow<LogState> = _state.asStateFlow()
    private var loading: Job? = null

    fun refresh() {
        loading?.cancel()
        _state.update { it.copy(loading = true) }
        loading = viewModelScope.launch {
            val wanted = _state.value
            val entries = withContext(Dispatchers.IO) {
                LogFiles.read(storage.dir, MAX_ENTRIES) { entry ->
                    // The next letter of a search ends this one.
                    ensureActive()
                    entry.level >= wanted.minLevel &&
                        (entry.message.contains(wanted.query, ignoreCase = true) ||
                            entry.tag.contains(wanted.query, ignoreCase = true))
                }
            }
            _state.update { it.copy(entries = entries, loading = false) }
        }
    }

    fun showFrom(level: LogLevel) {
        Log.trace(TAG) { "filter: from $level" }
        _state.update { it.copy(minLevel = level) }
        refresh()
    }

    fun search(query: String) {
        _state.update { it.copy(query = query) }
        refresh()
    }

    /** The engine process reads the level when it starts. */
    fun recordTrace(on: Boolean) {
        val level = if (on) LogLevel.TRACE else LogLevel.INFO
        Log.info(TAG) { "recorded level: $level" }
        try {
            storage.level = level
        } catch (e: IOException) {
            Log.error(TAG, e) { "cannot store the level" }
        }
        Log.level = level
        _state.update { it.copy(recordsTrace = on) }
    }

    fun export(target: Uri, redact: Boolean) {
        Log.info(TAG) { "export, redact=$redact" }
        val app = getApplication<Application>()
        val about = "Feldmark ${app.versionName()}\nAndroid ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}"
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val out = app.contentResolver.openOutputStream(target, "wt") ?: throw IOException("no stream")
                    out.use { LogExport.write(storage.dir, it, about, redact) }
                    ExportResult.DONE
                } catch (e: Exception) {
                    // Any document provider may be behind the address, with any exception.
                    Log.error(TAG, e) { "export failed" }
                    ExportResult.FAILED
                }
            }
            Log.trace(TAG) { "export: $result" }
            _state.update { it.copy(export = result) }
        }
    }

    fun exportShown() = _state.update { it.copy(export = null) }

    private companion object {
        const val TAG = "LogViewModel"
        const val MAX_ENTRIES = 5000
    }
}
