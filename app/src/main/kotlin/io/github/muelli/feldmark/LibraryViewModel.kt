// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.Tag
import io.github.muelli.feldmark.store.Card
import io.github.muelli.feldmark.store.CardKey
import io.github.muelli.feldmark.store.CardStore
import io.github.muelli.feldmark.store.ClassicImage
import io.github.muelli.feldmark.store.Dictionary
import io.github.muelli.feldmark.store.DictionaryStore
import io.github.muelli.feldmark.store.Dump
import io.github.muelli.feldmark.store.ImageProblem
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

data class OpenCard(
    val card: Card,
    val dumps: List<Dump> = emptyList(),
    val keys: List<SectorKeys> = emptyList(),
    /** Of a card that is not a MIFARE Classic. */
    val key: CardKey? = null,
)

/** A MIFARE Classic dump in the editor. [name] is that of the file with the [original]. */
data class OpenImage(val name: String, val original: ClassicImage, val image: ClassicImage = original) {
    val changes: List<Int> by lazy { image.changes(original) }
    val problems: List<ImageProblem> by lazy { image.problems() }
}

enum class LibraryMessage { EXPORTED, FAILED, NO_KEYS, NO_IMAGE, SAVED }

data class LibraryState(
    val cards: List<Card> = emptyList(),
    /** The user's own. */
    val dictionaries: List<Dictionary> = emptyList(),
    val clientDictionaries: List<Dictionary> = emptyList(),
    val open: OpenCard? = null,
    /** A dump of [open]. */
    val image: OpenImage? = null,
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

    private fun show(message: LibraryMessage) {
        Log.trace(TAG) { "message $message" }
        _state.update { it.copy(message = message) }
    }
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
        val card = existing?.updated(tag) ?: Card.of(tag, Instant.now())
        if (card != existing) cards.save(card)
        refresh()
        show(card)
    }

    fun open(id: String) = file { cards.load(id)?.let(::show) ?: refresh() }

    /** The card that was saved last. With [families], only one of these. */
    fun openNewest(families: Set<Family> = Family.entries.toSet()) = file {
        cards.list().firstOrNull { it.family in families }?.let(::show)
    }

    fun start(kind: WorkKind) {
        Log.trace(TAG) { "start $kind" }
        _state.value.open?.card?.let { work.start(it, kind) }
    }

    /** The user agreed to what [start] asks. */
    fun confirm(kind: WorkKind, target: WriteTarget) {
        Log.trace(TAG) { "confirm $kind" }
        _state.value.open?.card?.let { work.confirm(it, kind, target) }
    }

    fun close() {
        if (_state.value.open != null) Log.trace(TAG) { "close the card" }
        _state.update { it.copy(open = null, image = null) }
    }

    fun openImage(name: String) = withOpenCard { card ->
        Log.trace(TAG) { "open a dump" }
        val uidLength = card.uid?.split(" ")?.size ?: 4
        val image = ClassicImage.of(cards.readDump(card.id, name), uidLength)
        if (image == null) show(LibraryMessage.NO_IMAGE) else _state.update { it.copy(image = OpenImage(name, image)) }
    }

    fun closeImage() {
        Log.trace(TAG) { "close the dump" }
        _state.update { it.copy(image = null) }
    }

    /** [hex] has 32 digits. */
    fun editBlock(number: Int, hex: String) {
        Log.trace(TAG) { "change block $number" }
        work.forgetResult()
        _state.update { state -> state.copy(image = state.image?.let { it.copy(image = it.image.with(number, hex)) }) }
    }

    /** Puts one block of the file back, exactly as it was. */
    fun undoBlock(number: Int) {
        Log.trace(TAG) { "undo block $number" }
        work.forgetResult()
        _state.update { state -> state.copy(image = state.image?.let { it.copy(image = it.image.restore(number, it.original)) }) }
    }

    /** As a new file. The one that was opened stays. */
    fun saveImage() = withOpenCard { card ->
        val open = _state.value.image ?: return@withOpenCard
        val saved = cards.addDump(card.id, "${open.name.substringBeforeLast('.').removeSuffix(EDITED)}$EDITED.bin", open.image.content())
        _state.update { it.copy(image = OpenImage(saved.name, open.image), message = LibraryMessage.SAVED) }
        showFilesOf(card)
    }

    private fun withImage(what: (Card, ClassicImage) -> Unit) {
        val state = _state.value
        what(state.open?.card ?: return, state.image?.image ?: return)
    }

    fun prepareWrite() = withImage(work::prepareWrite)
    fun write(target: WriteTarget) = withImage { card, image -> work.write(card, image, target) }
    fun cancelWrite() = work.cancelWrite()
    fun emulate() = withImage(work::emulate)

    private fun show(card: Card) {
        // Never its name or ID.
        if (_state.value.open?.card?.id != card.id) Log.trace(TAG) { "open a card: ${card.family}" }
        work.collect(card)
        val open = OpenCard(card, cards.dumps(card.id), cards.keys(card.id), cards.key(card.id))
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
        Log.trace(TAG) { "delete the card" }
        close()
        cards.delete(card.id)
        refresh()
    }

    /** Shows the files again, but keeps the text that the user is typing. */
    private fun showFilesOf(card: Card) {
        if (_state.value.open?.card?.id == card.id) show(_state.value.open?.card ?: card)
    }

    fun importDump(source: Uri) = withOpenCard { card ->
        Log.trace(TAG) { "import a dump" }
        val file = files.read(source)
        cards.addDump(card.id, file.name, file.content)
        if (card.family == Family.MIFARE_CLASSIC) {
            // Known keys stay.
            cards.addKeys(card.id, MifareClassicDump.foundKeys(file.content), replace = false)
        }
        showFilesOf(card)
    }

    fun exportDump(name: String, target: Uri) = withOpenCard { card ->
        Log.trace(TAG) { "export a dump" }
        files.write(target, cards.readDump(card.id, name))
        show(LibraryMessage.EXPORTED)
    }

    fun deleteKeys() = withOpenCard { card ->
        Log.trace(TAG) { "delete the keys" }
        cards.deleteKeys(card.id)
        showFilesOf(card)
    }

    fun deleteDump(name: String) = withOpenCard { card ->
        Log.trace(TAG) { "delete a dump" }
        cards.deleteDump(card.id, name)
        showFilesOf(card)
    }

    fun importDictionary(source: Uri) = file {
        Log.trace(TAG) { "import a dictionary" }
        val file = files.read(source)
        if (dictionaries.add(file.name, file.content) == null) show(LibraryMessage.NO_KEYS)
        refresh()
    }

    fun exportDictionary(name: String, target: Uri) = file {
        Log.trace(TAG) { "export a dictionary" }
        files.write(target, dictionaries.read(name))
        show(LibraryMessage.EXPORTED)
    }

    fun deleteDictionary(name: String) = file {
        Log.trace(TAG) { "delete a dictionary" }
        dictionaries.delete(name)
        refresh()
    }

    private companion object {
        const val TAG = "LibraryViewModel"
        const val EDITED = "-edited"
    }
}
