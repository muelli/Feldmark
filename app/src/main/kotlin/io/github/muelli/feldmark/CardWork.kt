// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import io.github.muelli.feldmark.engine.CommandResult
import io.github.muelli.feldmark.engine.EngineSession
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.parser.AttackStep
import io.github.muelli.feldmark.parser.ClassicSize
import io.github.muelli.feldmark.parser.KeyType
import io.github.muelli.feldmark.parser.MifareClassic
import io.github.muelli.feldmark.store.Card
import io.github.muelli.feldmark.store.CardStore
import io.github.muelli.feldmark.store.DictionaryStore
import io.github.muelli.feldmark.store.MifareClassicDump
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class WorkKind { FIND_KEYS, DUMP, READER }

/** [ENDED]: the command ended without a dump. */
enum class WorkStatus { CHECKING, RUNNING, DONE, STOPPED, NO_CARD, OTHER_CARD, ENDED, FAILED }

data class WorkState(
    val cardId: String,
    val kind: WorkKind,
    val status: WorkStatus = WorkStatus.CHECKING,
    val step: AttackStep? = null,
    val target: Pair<Int, KeyType>? = null,
) {
    val running get() = status == WorkStatus.CHECKING || status == WorkStatus.RUNNING
}

/**
 * Long work on a saved MIFARE Classic card. It belongs to the app and not to a screen, so it goes on when the
 * user leaves. Each key is saved as soon as the client names it.
 *
 * [home] is the client's folder. [clientKeys] is the text of its key dictionary. [io] must run one thing at a
 * time, in order.
 */
class CardWork(
    private val session: EngineSession,
    private val cards: CardStore,
    private val dictionaries: DictionaryStore,
    private val home: File,
    private val clientKeys: () -> String,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) {
    private val _state = MutableStateFlow<WorkState?>(null)

    /** The current work, or the latest. */
    val state: StateFlow<WorkState?> = _state.asStateFlow()

    private val _changed = MutableSharedFlow<String>(extraBufferCapacity = 64)

    /** The id of a card with new keys or dumps. */
    val changed: SharedFlow<String> = _changed.asSharedFlow()

    private var job: Job? = null

    fun start(card: Card, kind: WorkKind) {
        if (job?.isActive == true) return
        _state.value = WorkState(card.id, kind)
        job = scope.launch(io) {
            Log.info(TAG) { "$kind starts" }
            val status = try {
                when (kind) {
                    WorkKind.FIND_KEYS -> findKeys(card)
                    WorkKind.DUMP -> dump(card)
                    WorkKind.READER -> imitate(card)
                }
            } catch (e: Exception) {
                // Files can fail in many ways, and nobody else would catch it.
                Log.error(TAG, e) { "$kind failed" }
                WorkStatus.FAILED
            }
            _state.update { it?.copy(status = status) }
            Log.info(TAG) { "$kind: $status" }
        }
    }

    private suspend fun findKeys(card: Card): WorkStatus {
        checkCard(card)?.let { return it }
        // The keys of the card come first, so that a second run is quick.
        val known = cards.keys(card.id).flatMap { listOfNotNull(it.a, it.b) }
        val own = dictionaries.list().map { dictionaries.read(it.name).decodeToString() }
        val keys = known + (own + clientKeys()).flatMap { text -> KEY.findAll(text).map { it.value.uppercase() } }
        return withFile("feldmark.dic", keys.distinct().joinToString("\n", postfix = "\n").encodeToByteArray()) {
            read(card, "hf mf autopwn -v -f $it")
        }
    }

    private suspend fun dump(card: Card): WorkStatus {
        checkCard(card)?.let { return it }
        val size = ClassicSize.of(card.type)
        return withFile("feldmark-key.bin", MifareClassicDump.keyFile(cards.keys(card.id), size)) {
            read(card, "hf mf dump ${size.option} -k $it")
        }
    }

    private suspend fun imitate(card: Card): WorkStatus {
        val size = ClassicSize.of(card.type)
        val dump = cards.dumps(card.id).firstNotNullOfOrNull { MifareClassicDump.bytes(cards.readDump(card.id, it.name)) }
        val image = MifareClassicDump.image(dump, cards.keys(card.id), size)
        val loaded = withFile("feldmark-image.bin", image) { session.run("hf mf eload ${size.option} -f $it") }
        if (loaded == null || loaded.code != 0) return WorkStatus.FAILED
        if (loaded.stopped) return WorkStatus.STOPPED
        // -e keeps it going after the first key.
        val result = run(card, "hf mf sim ${size.option} -u ${hex(card)} -i -x -e") ?: return WorkStatus.FAILED
        // It goes on until the user stops it.
        return if (result.stopped) WorkStatus.DONE else WorkStatus.FAILED
    }

    /** Null if [card] is the one on the antenna. The keys of another card must not end up in its folder. */
    private suspend fun checkCard(card: Card): WorkStatus? {
        val result = session.run("hf 14a reader") ?: return WorkStatus.FAILED
        val uid = MifareClassic.uid(result.lines)
        return when {
            result.stopped -> WorkStatus.STOPPED
            uid == null -> WorkStatus.NO_CARD
            uid != card.uid -> WorkStatus.OTHER_CARD
            else -> null
        }
    }

    private suspend fun read(card: Card, command: String): WorkStatus {
        val result = run(card, command)
        val dumped = takeFiles(card)
        return when {
            result == null -> WorkStatus.FAILED
            result.stopped -> WorkStatus.STOPPED
            dumped -> WorkStatus.DONE
            else -> WorkStatus.ENDED
        }
    }

    private suspend fun run(card: Card, command: String): CommandResult? {
        _state.update { it?.copy(status = WorkStatus.RUNNING) }
        return session.run(command) { line -> scope.launch(io) { follow(card, line) } }
    }

    private fun follow(card: Card, line: String) {
        val step = MifareClassic.step(line)
        val target = MifareClassic.target(line)
        // A new step first has no target.
        if (step != null || target != null) _state.update { it?.copy(step = step ?: it.step, target = target) }
        val keys = MifareClassic.keys(line)
        if (keys.isNotEmpty() && cards.addKeys(card.id, keys)) _changed.tryEmit(card.id)
    }

    /**
     * Fetches what the client saved about [card] for commands that the user typed, or for work that outlived the UI.
     * Not while a command runs, as its files may be incomplete. Work that runs fetches its own files, and has to
     * see whether there is a dump.
     */
    fun collect(card: Card) {
        if (!session.state.value.running && _state.value?.running != true) takeFiles(card)
    }

    /** Moves the client's files about [card] into its folder. True if there was a dump. */
    private fun takeFiles(card: Card): Boolean {
        if (card.uid == null) return false
        val name = Regex("hf-mfp?-${hex(card)}-(key|dump)(-\\d{3})?\\.(bin|json)")
        val files = home.listFiles().orEmpty().filter { name.matches(it.name) }.sortedBy { it.lastModified() }
        if (files.isEmpty()) return false
        val binary = files.filter { it.extension == "bin" }
        val (keys, dumps) = binary.partition { "-key" in it.name }
        // The output says more than the key file, so keys from there stay.
        // After those of the size, the client may add a hidden one that has another number on the card.
        val sectors = ClassicSize.of(card.type).sectors
        for (file in keys) {
            cards.addKeys(card.id, MifareClassicDump.fromKeyFile(file.readBytes()).filter { it.sector < sectors }, replace = false)
        }
        dumps.forEach { cards.addDump(card.id, it.name, it.readBytes()) }
        // The .json files hold the same as the .bin files.
        files.forEach { it.delete() }
        _changed.tryEmit(card.id)
        return dumps.isNotEmpty()
    }

    /** The files hold keys, so they go as soon as the client has read them. */
    private suspend fun <T> withFile(name: String, content: ByteArray, use: suspend (path: String) -> T): T {
        home.mkdirs()
        val file = home.resolve(name)
        try {
            file.writeBytes(content)
            return use(file.path)
        } finally {
            file.delete()
        }
    }

    private fun hex(card: Card) = card.uid.orEmpty().replace(" ", "").uppercase(Locale.ROOT)

    private companion object {
        const val TAG = "CardWork"
        val KEY = Regex("^[0-9A-Fa-f]{12}(?![0-9A-Za-z])", RegexOption.MULTILINE)
    }
}
