// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.muelli.feldmark.engine.EngineSession
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.parser.ClientOutput
import io.github.muelli.feldmark.parser.Tag
import io.github.muelli.feldmark.store.Action
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the app does now, or how the search ended. */
enum class IdentifyStatus { NOT_STARTED, HIGH_FREQUENCY, DETAILS, LOW_FREQUENCY, DONE, STOPPED, INCOMPLETE }

data class IdentifyState(val status: IdentifyStatus = IdentifyStatus.NOT_STARTED, val tags: List<Tag> = emptyList())

/** One tap: search both frequencies, and read what the tag tells without a key. */
class IdentifyViewModel(private val session: EngineSession, private val journal: Journal) : ViewModel() {
    private val _state = MutableStateFlow(IdentifyState())
    val state: StateFlow<IdentifyState> = _state.asStateFlow()
    private var job: Job? = null

    fun identify() {
        if (job?.isActive == true) return
        val deed = Deed(Action.IDENTIFY)
        job = viewModelScope.launch(deed) {
            _state.value = IdentifyState()
            val status = search()
            _state.update { it.copy(status = status) }
            journal.outcome(deed, Journal.words(status), _state.value.tags)
            Log.info(TAG) { "$status, families: ${_state.value.tags.map { it.family }}" }
        }
    }

    private suspend fun search(): IdentifyStatus {
        val hf = ClientOutput.hfSearch(run(IdentifyStatus.HIGH_FREQUENCY, ClientOutput.HF_SEARCH) { return it })
        _state.update { it.copy(tags = hf.tags) }
        hf.tags.forEachIndexed { index, tag ->
            val (command, read) = ClientOutput.infoFor(tag) ?: return@forEachIndexed
            val more = read(run(IdentifyStatus.DETAILS, command) { return it })
            _state.update { state ->
                state.copy(tags = state.tags.mapIndexed { i, old -> if (i == index) old.with(more) else old })
            }
        }
        val lf = ClientOutput.lfSearch(run(IdentifyStatus.LOW_FREQUENCY, ClientOutput.LF_SEARCH) { return it })
        _state.update { it.copy(tags = it.tags + lf.tags) }
        return if (hf.complete && lf.complete) IdentifyStatus.DONE else IdentifyStatus.INCOMPLETE
    }

    private suspend inline fun run(step: IdentifyStatus, command: String, end: (IdentifyStatus) -> Nothing): List<String> {
        _state.update { it.copy(status = step) }
        val result = session.run(command) ?: end(IdentifyStatus.INCOMPLETE)
        return if (result.stopped) end(IdentifyStatus.STOPPED) else result.lines
    }

    private companion object {
        const val TAG = "IdentifyViewModel"
    }
}
