// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.muelli.feldmark.engine.EngineSession
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.parser.ChipCommand
import io.github.muelli.feldmark.parser.ClientOutput
import io.github.muelli.feldmark.parser.SniffKind
import io.github.muelli.feldmark.parser.SniffOutput
import io.github.muelli.feldmark.parser.SniffedFrame
import io.github.muelli.feldmark.parser.Tag
import io.github.muelli.feldmark.store.Action
import java.io.File
import java.util.Collections
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [READING]: the Proxmark has stopped listening, and the client fetches the record. */
enum class SniffStatus { NOT_STARTED, LISTENING, READING, DONE, NOTHING, FAILED }

data class SniffState(
    val kind: SniffKind = SniffKind.MIFARE_CLASSIC,
    val status: SniffStatus = SniffStatus.NOT_STARTED,
    val frames: List<SniffedFrame> = emptyList(),
    val keys: List<String> = emptyList(),
    val tags: List<Tag> = emptyList(),
    val chip: List<ChipCommand> = emptyList(),
    /** The client's own file, for the desktop client. */
    val trace: ByteArray? = null,
    val export: ExportResult? = null,
) {
    val running get() = status == SniffStatus.LISTENING || status == SniffStatus.READING
    val password get() = SniffOutput.password(chip)
}

/** Listens to a reader and a card, and shows what they said. [home] is the client's folder. */
class SniffViewModel(
    private val session: EngineSession,
    private val journal: Journal,
    private val files: UserFiles,
    private val home: File,
    private val io: CoroutineDispatcher,
) : ViewModel() {
    private val _state = MutableStateFlow(SniffState())
    val state: StateFlow<SniffState> = _state.asStateFlow()
    private var job: Job? = null

    /** A new choice drops the old record. */
    fun choose(kind: SniffKind) {
        if (!_state.value.running && kind != _state.value.kind) _state.value = SniffState(kind)
    }

    fun start() {
        if (job?.isActive == true) return
        val kind = _state.value.kind
        val deed = Deed(Action.SNIFF)
        _state.value = SniffState(kind, SniffStatus.LISTENING)
        job = viewModelScope.launch(io + deed) {
            val status = sniff(kind)
            _state.update { it.copy(status = status) }
            val now = _state.value
            Log.info(TAG) { "$kind: $status, ${now.frames.size} messages, ${now.keys.size} keys" }
            journal.outcome(deed, summary(now), now.tags)
        }
    }

    private fun summary(state: SniffState): String = buildList {
        add("${Journal.words(state.kind)}: ${Journal.words(state.status)}")
        if (state.frames.isNotEmpty()) add("${state.frames.size} messages")
        if (state.keys.isNotEmpty()) add("keys: ${state.keys.size}")
        if (state.chip.isNotEmpty()) add("${state.chip.size} commands")
    }.joinToString(", ")

    private suspend fun sniff(kind: SniffKind): SniffStatus {
        val heard = run(kind.command) ?: return SniffStatus.FAILED
        _state.update { it.copy(status = SniffStatus.READING) }
        return when (kind) {
            SniffKind.T5577 -> {
                val commands = SniffOutput.chipCommands(heard)
                _state.update { it.copy(chip = commands) }
                found(commands)
            }
            SniffKind.BADGE -> {
                val tags = ClientOutput.lfSearch(read(kind) ?: return SniffStatus.FAILED).tags
                _state.update { it.copy(tags = tags) }
                found(tags)
            }
            else -> {
                val lines = read(kind) ?: return SniffStatus.FAILED
                val frames = SniffOutput.frames(lines)
                val trace = if (frames.isEmpty()) null else trace()
                _state.update { it.copy(frames = frames, keys = SniffOutput.keys(lines), trace = trace) }
                found(frames)
            }
        }
    }

    private suspend fun read(kind: SniffKind) = run(checkNotNull(kind.list))

    private fun found(what: List<Any>) = if (what.isEmpty()) SniffStatus.NOTHING else SniffStatus.DONE

    /** All lines, because the session keeps only the latest. Null if the command failed. */
    private suspend fun run(command: String): List<String>? {
        val lines = Collections.synchronizedList(mutableListOf<String>())
        val result = session.run(command) { lines += it } ?: return null
        // Stop is the usual end of a sniff. The client then still gives the code of a success.
        return if (result.code == 0) lines.toList() else null
    }

    /** What `trace list` has just fetched. Null if the client could not save it, which spoils nothing else. */
    private suspend fun trace(): ByteArray? {
        home.mkdirs()
        val file = home.resolve("feldmark-sniff.trace")
        return try {
            file.delete()
            run("trace save -1 -f ${file.path}")
            if (file.exists()) file.readBytes() else null
        } finally {
            file.delete()
        }
    }

    fun export(target: Uri) {
        val trace = _state.value.trace ?: return
        viewModelScope.launch {
            val result = withContext(io) {
                try {
                    files.write(target, trace)
                    ExportResult.DONE
                } catch (e: Exception) {
                    // Any document provider may be behind the address, with any exception.
                    Log.error(TAG, e) { "export failed" }
                    ExportResult.FAILED
                }
            }
            _state.update { it.copy(export = result) }
        }
    }

    fun exportShown() = _state.update { it.copy(export = null) }

    private companion object {
        const val TAG = "SniffViewModel"
    }
}
