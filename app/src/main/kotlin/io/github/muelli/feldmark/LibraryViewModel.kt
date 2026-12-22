// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.FoundKey
import io.github.muelli.feldmark.parser.KeyType
import io.github.muelli.feldmark.parser.Tag
import io.github.muelli.feldmark.store.Card
import io.github.muelli.feldmark.store.CardStore
import io.github.muelli.feldmark.store.Dictionary
import io.github.muelli.feldmark.store.DictionaryStore
import io.github.muelli.feldmark.store.Dump
import io.github.muelli.feldmark.store.MifareClassicDump
import io.github.muelli.feldmark.store.SectorKeys
import java.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class OpenCard(val card: Card, val dumps: List<Dump> = emptyList(), val keys: List<SectorKeys> = emptyList())

enum class LibraryMessage { EXPORTED, FAILED, NO_KEYS }

data class LibraryState(
    val cards: List<Card> = emptyList(),
    /** The user's own. */
    val dictionaries: List<Dictionary> = emptyList(),
    val clientDictionaries: List<Dictionary> = emptyList(),
    val open: OpenCard? = null,
    val message: LibraryMessage? = null,
)

class LibraryViewModel(
    private val cards: CardStore,
    private val dictionaries: DictionaryStore,
    private val files: UserFiles,
    private val work: CardWork,
    private val clientDictionaries: () -> List<Dictionary>,
    /** The one of [work]. */
    private val io: CoroutineDispatcher,
) : ViewModel() {
    private val _state = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = _state.asStateFlow()
    val workState: StateFlow<WorkState?> = work.state

    init {
        file {
            refresh()
            val shipped = clientDictionaries()
            _state.update { it.copy(clientDictionaries = shipped) }
        }
        viewModelScope.launch {
            work.changed.collect { id -> file { _state.value.open?.card?.takeIf { it.id == id }?.let(::showFilesOf) } }
        }
    }

    /** Runs on [io]. A failure becomes a message, never a crash: files can fail in many ways. */
    private fun file(what: () -> Unit) {
        viewModelScope.launch {
            withContext(io) {
                try {
                    what()
                } catch (e: Exception) {
                    Log.error(TAG, e) { "file access failed" }
                    show(LibraryMessage.FAILED)
                }
            }
        }
    }

    private fun show(message: LibraryMessage) = _state.update { it.copy(message = message) }
    fun messageShown() = _state.update { it.copy(message = null) }

    private fun refresh() {
        val list = cards.list()
        val own = dictionaries.list()
        _state.update { it.copy(cards = list, dictionaries = own) }
    }

    /** The saved card for [tag], if there is one. */
    fun saved(tag: Tag, cards: List<Card>): Card? = Card.idOf(tag)?.let { id -> cards.firstOrNull { it.id == id } }

    /** Opens the card for [tag], and saves it first if it is new. */
    fun save(tag: Tag) = file {
        val existing = Card.idOf(tag)?.let(cards::load)
        // The search may know more by now, for example how the card can be rewritten.
        val card = existing?.copy(type = tag.name, magic = tag.magic.ifEmpty { existing.magic }) ?: Card.of(tag, Instant.now())
        if (card != existing) cards.save(card)
        refresh()
        show(card)
    }

    fun open(id: String) = file { cards.load(id)?.let(::show) ?: refresh() }

    fun start(kind: WorkKind) {
        _state.value.open?.card?.let { work.start(it, kind) }
    }

    fun close() = _state.update { it.copy(open = null) }

    private fun show(card: Card) {
        work.collect(card)
        val open = OpenCard(card, cards.dumps(card.id), cards.keys(card.id))
        _state.update { it.copy(open = open) }
    }

    /** Shows the change at once and saves it. */
    fun edit(change: (Card) -> Card) {
        val open = _state.value.open ?: return
        val card = change(open.card)
        _state.update { state ->
            state.copy(open = open.copy(card = card), cards = state.cards.map { if (it.id == card.id) card else it })
        }
        file { cards.save(card) }
    }

    private fun withOpenCard(what: (Card) -> Unit) {
        val card = _state.value.open?.card ?: return
        file { what(card) }
    }

    fun deleteCard() = withOpenCard { card ->
        close()
        cards.delete(card.id)
        refresh()
    }

    /** Shows the files again, but keeps the text that the user is typing. */
    private fun showFilesOf(card: Card) {
        if (_state.value.open?.card?.id == card.id) show(_state.value.open?.card ?: card)
    }

    fun importDump(source: Uri) = withOpenCard { card ->
        val file = files.read(source)
        cards.addDump(card.id, file.name, file.content)
        if (card.family == Family.MIFARE_CLASSIC) {
            // All zeros stand for a key that the card did not give away. Known keys stay.
            val keys = MifareClassicDump.keys(file.content).flatMap { (sector, a, b) ->
                listOfNotNull(a?.let { FoundKey(sector, KeyType.A, it) }, b?.let { FoundKey(sector, KeyType.B, it) })
            }
            cards.addKeys(card.id, keys.filter { it.key != "000000000000" }, replace = false)
        }
        showFilesOf(card)
    }

    fun exportDump(name: String, target: Uri) = withOpenCard { card ->
        files.write(target, cards.readDump(card.id, name))
        show(LibraryMessage.EXPORTED)
    }

    fun deleteKeys() = withOpenCard { card ->
        cards.deleteKeys(card.id)
        showFilesOf(card)
    }

    fun deleteDump(name: String) = withOpenCard { card ->
        cards.deleteDump(card.id, name)
        showFilesOf(card)
    }

    fun importDictionary(source: Uri) = file {
        val file = files.read(source)
        if (dictionaries.add(file.name, file.content) == null) show(LibraryMessage.NO_KEYS)
        refresh()
    }

    fun exportDictionary(name: String, target: Uri) = file {
        files.write(target, dictionaries.read(name))
        show(LibraryMessage.EXPORTED)
    }

    fun deleteDictionary(name: String) = file {
        dictionaries.delete(name)
        refresh()
    }

    private companion object {
        const val TAG = "LibraryViewModel"
    }
}
