// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.muelli.feldmark.engine.EngineSession
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.parser.CommandTree
import io.github.muelli.feldmark.parser.Completion
import io.github.muelli.feldmark.store.LineFile
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TerminalState(
    val line: String = "",
    val completions: List<Completion> = emptyList(),
    /** What the command does. */
    val help: String = "",
    /** The newest first. */
    val history: List<String> = emptyList(),
    val snippets: List<String> = emptyList(),
    /** The history is on the screen. */
    val browsing: Boolean = false,
) {
    val isSnippet get() = line.trim() in snippets
}

/** The command line. History and snippets are in the app's own files and can hold keys, like the log. */
class TerminalViewModel(
    private val session: EngineSession,
    private val history: LineFile,
    private val snippets: LineFile,
    private val io: CoroutineDispatcher,
    loadTree: () -> CommandTree = CommandTree::load,
) : ViewModel() {
    private val _state = MutableStateFlow(TerminalState())
    val state: StateFlow<TerminalState> = _state.asStateFlow()

    @Volatile
    private var tree: CommandTree? = null

    /** Where the arrow keys are in the history, and what was typed before. */
    private var position = -1
    private var draft = ""

    init {
        viewModelScope.launch(io) {
            tree = loadTree()
            _state.update { complete(it) }
        }
        file { showHistory(history.list()) }
        file { showSnippets(snippets.list()) }
    }

    fun setLine(line: String) {
        position = -1
        show(line)
    }

    private fun show(line: String) = _state.update { complete(it.copy(line = line, browsing = false)) }

    private fun complete(state: TerminalState) =
        state.copy(completions = tree?.complete(state.line).orEmpty(), help = tree?.command(state.line)?.help.orEmpty())

    /** For the Tab key. */
    fun completeFirst() {
        _state.value.completions.firstOrNull()?.let { setLine(it.text) }
    }

    fun older() = move(1)
    fun newer() = move(-1)

    private fun move(step: Int) {
        val lines = _state.value.history
        if (position == -1) draft = _state.value.line
        val next = (position + step).coerceIn(-1, lines.lastIndex)
        if (next == position) return
        position = next
        show(if (next == -1) draft else lines[next])
    }

    fun browse(on: Boolean) = _state.update { it.copy(browsing = on) }

    fun run(line: String = _state.value.line) {
        val command = line.trim()
        when {
            command.isEmpty() -> return
            // The client's own command clears a real terminal.
            command == "clear" -> session.clearConsole()
            !session.execute(command) -> return
        }
        setLine("")
        file { showHistory(history.add(command)) }
    }

    fun toggleSnippet() {
        val line = _state.value.line.trim()
        if (line.isEmpty()) return
        file { showSnippets(if (line in snippets.list()) snippets.remove(line) else snippets.add(line)) }
    }

    fun clearHistory() {
        position = -1
        browse(false)
        file { showHistory(history.clear()) }
    }

    private fun file(what: () -> Unit) {
        viewModelScope.launch(io) {
            try {
                what()
            } catch (e: IOException) {
                Log.error(TAG, e) { "cannot read or write the history or the snippets" }
            }
        }
    }

    private fun showHistory(lines: List<String>) = _state.update { it.copy(history = lines) }
    private fun showSnippets(lines: List<String>) = _state.update { it.copy(snippets = lines) }

    companion object {
        private const val TAG = "TerminalViewModel"

        /** Until the user changes them. All of them only read. */
        val SNIPPETS = listOf(
            "hf search", "lf search", "hw status", "hw tune", "hw version", "hf 14a info", "hf mf info", "hf mfu info",
            "hf iclass info", "hf 15 info", "lf t55xx detect", "trace list -t raw",
        )
    }
}
