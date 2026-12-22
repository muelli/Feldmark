// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import io.github.muelli.feldmark.engine.CommandResult
import io.github.muelli.feldmark.engine.EngineSession
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.parser.AttackStep
import io.github.muelli.feldmark.parser.CardWriter
import io.github.muelli.feldmark.parser.ClassicSize
import io.github.muelli.feldmark.parser.ClientOutput
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.KeyType
import io.github.muelli.feldmark.parser.MifareClassic
import io.github.muelli.feldmark.parser.Tag
import io.github.muelli.feldmark.parser.WriteMethod
import io.github.muelli.feldmark.store.Card
import io.github.muelli.feldmark.store.CardStore
import io.github.muelli.feldmark.store.ClassicImage
import io.github.muelli.feldmark.store.DictionaryStore
import io.github.muelli.feldmark.store.MifareClassicDump
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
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

enum class WorkKind { FIND_KEYS, DUMP, READER, WRITE, EMULATE }

/**
 * [ENDED]: the command ended without a dump. The others from [CONFIRM] on are for writing. [CONFIRM]: the card can
 * be written, if the user wants to.
 */
enum class WorkStatus {
    CHECKING, RUNNING, DONE, STOPPED, NO_CARD, OTHER_CARD, ENDED, FAILED, CONFIRM, NOT_WRITABLE, TOO_SMALL, PARTLY, UID_STAYED
}

/** The card on the antenna that shall be overwritten. */
data class WriteTarget(val tag: Tag, val method: WriteMethod)

data class WorkState(
    val cardId: String,
    val kind: WorkKind,
    val status: WorkStatus = WorkStatus.CHECKING,
    val step: AttackStep? = null,
    val target: Pair<Int, KeyType>? = null,
    val overwrite: WriteTarget? = null,
    /** The numbers of the blocks that are on the card. */
    val written: Set<Int> = emptySet(),
    val blocks: Int = 0,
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

    fun start(card: Card, kind: WorkKind) = start(WorkState(card.id, kind)) {
        when (kind) {
            WorkKind.FIND_KEYS -> findKeys(card)
            WorkKind.DUMP -> dump(card)
            WorkKind.READER -> imitate(card)
            WorkKind.WRITE, WorkKind.EMULATE -> error("needs an image")
        }
    }

    /** Looks at the card on the antenna. If it can take [image], the user has to confirm, and [write] follows. */
    fun prepareWrite(card: Card, image: ClassicImage) = start(WorkState(card.id, WorkKind.WRITE)) { findTarget(image) }

    fun write(card: Card, image: ClassicImage, target: WriteTarget) =
        start(WorkState(card.id, WorkKind.WRITE, overwrite = target)) { overwrite(image, target) }

    fun emulate(card: Card, image: ClassicImage) = start(WorkState(card.id, WorkKind.EMULATE)) { emulate(image) }

    /** The user does not want to overwrite the card. */
    fun cancelWrite() = _state.update { if (it?.status == WorkStatus.CONFIRM) null else it }

    private fun start(state: WorkState, what: suspend () -> WorkStatus) {
        if (job?.isActive == true) return
        _state.value = state
        val kind = state.kind
        job = scope.launch(io) {
            Log.info(TAG) { "$kind starts" }
            val status = try {
                what()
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
        load(image, size)?.let { return it }
        // -e keeps it going after the first key.
        val result = attack(card, "hf mf sim ${size.option} -u ${hex(card)} -i -x -e") ?: return WorkStatus.FAILED
        // It goes on until the user stops it.
        return if (result.stopped) WorkStatus.DONE else WorkStatus.FAILED
    }

    /** Fills the memory that the Proxmark imitates a card with. Null if that worked. */
    private suspend fun load(image: ByteArray, size: ClassicSize): WorkStatus? {
        val loaded = withFile("feldmark-image.bin", image) { session.run("hf mf eload ${size.option} -f $it") }
        return when {
            loaded == null || loaded.code != 0 -> WorkStatus.FAILED
            loaded.stopped -> WorkStatus.STOPPED
            else -> null
        }
    }

    private suspend fun emulate(image: ClassicImage): WorkStatus {
        load(image.complete(), image.size)?.let { return it }
        val result = run("hf mf sim ${image.size.option} -u ${hex(image.uid)} -i") {} ?: return WorkStatus.FAILED
        // Without a reader attack, the client does not tell the Proxmark to end. Any command does.
        session.run("hw ping")
        return if (result.stopped) WorkStatus.DONE else WorkStatus.FAILED
    }

    private suspend fun findTarget(image: ClassicImage): WorkStatus {
        val result = session.run("hf search") ?: return WorkStatus.FAILED
        if (result.stopped) return WorkStatus.STOPPED
        val tag = ClientOutput.hfSearch(result.lines).tags.firstOrNull() ?: return WorkStatus.NO_CARD
        if (tag.family != Family.MIFARE_CLASSIC) return WorkStatus.NOT_WRITABLE
        if (ClassicSize.of(tag.name).sectors < image.size.sectors) return WorkStatus.TOO_SMALL
        // The client recognises some magic cards only with the default key. The card itself, or a copy, stays writable.
        val method = WriteMethod.of(tag.magic) ?: WriteMethod.ORDINARY.takeIf { tag.id == image.uid } ?: return WorkStatus.NOT_WRITABLE
        Log.info(TAG) { "the card can be written: $method" }
        _state.update { it?.copy(overwrite = WriteTarget(tag, method)) }
        return WorkStatus.CONFIRM
    }

    private suspend fun overwrite(image: ClassicImage, target: WriteTarget): WorkStatus {
        // The user may have changed the card while the question was open.
        checkUid(target.tag.id)?.let { return it }
        val ordinary = target.method == WriteMethod.ORDINARY
        val blockZeroApart = ordinary || target.method == WriteMethod.GEN_3
        // Block 0 of such a card refuses to be written with the others.
        val needed = (0 until image.blocks).toSet() - if (blockZeroApart) setOf(0) else emptySet()
        _state.update { it?.copy(blocks = needed.size) }
        val content = image.complete()
        val option = image.size.option
        val result = withFile("feldmark-image.bin", content) { path ->
            when (target.method) {
                WriteMethod.GEN_1A -> loadAll("hf mf cload $option -f $path", needed)
                WriteMethod.GDM -> loadAll("hf mf cload $option --gdm -f $path", needed)
                WriteMethod.GTU -> loadAll("hf mf gload $option -f $path", needed)
                WriteMethod.GEN_3 -> {
                    val first = run("hf mf gen3blk -d ${image.block(0)}") {}
                    if (first == null || first.code != 0 || first.stopped) first else restore(target, image.size, path, needed)
                }
                WriteMethod.GEN_2, WriteMethod.WRITE_ONCE, WriteMethod.ORDINARY -> restore(target, image.size, path, needed)
            }
        }
        val written = _state.value?.written.orEmpty()
        if (ordinary) saveNewKeys(target, content, written)
        return when {
            result == null -> WorkStatus.FAILED
            result.stopped -> WorkStatus.STOPPED
            written.isEmpty() -> WorkStatus.FAILED
            written.size < needed.size -> WorkStatus.PARTLY
            else -> when (val status = checkUid(image.uid)) {
                null -> WorkStatus.DONE
                WorkStatus.OTHER_CARD -> WorkStatus.UID_STAYED
                else -> status
            }
        }
    }

    private suspend fun loadAll(command: String, needed: Set<Int>): CommandResult? = run(command) {}?.also { result ->
        if (CardWriter.loaded(result.lines) >= needed.size) _state.update { it?.copy(written = needed) }
    }

    /** Logs in with the keys that the card has now. An unknown one is likely that of a new card. */
    private suspend fun restore(target: WriteTarget, size: ClassicSize, image: String, needed: Set<Int>): CommandResult? {
        val keys = Card.idOf(target.tag)?.let(cards::keys).orEmpty()
        val written = mutableSetOf<Int>()
        val result = withFile("feldmark-key.bin", MifareClassicDump.keyFile(keys, size)) { path ->
            run("hf mf restore ${size.option} --ka -k $path -f $image") { line ->
                CardWriter.written(line)?.takeIf { it in needed }?.let { block ->
                    written += block
                    _state.update { it?.copy(written = written.toSet()) }
                }
            }
        }
        return result
    }

    /** A card that was already in the library may have other keys now. */
    private fun saveNewKeys(target: WriteTarget, content: ByteArray, written: Set<Int>) {
        val id = Card.idOf(target.tag) ?: return
        val keys = MifareClassicDump.foundKeys(content).filter { ClassicImage.firstBlock(it.sector + 1) - 1 in written }
        if (cards.addKeys(id, keys)) _changed.tryEmit(id)
    }

    /** Null if [card] is the one on the antenna. The keys of another card must not end up in its folder. */
    private suspend fun checkCard(card: Card): WorkStatus? = checkUid(card.uid)

    private suspend fun checkUid(expected: String?): WorkStatus? {
        val result = session.run("hf 14a reader") ?: return WorkStatus.FAILED
        val uid = MifareClassic.uid(result.lines)
        return when {
            result.stopped -> WorkStatus.STOPPED
            uid == null -> WorkStatus.NO_CARD
            uid != expected -> WorkStatus.OTHER_CARD
            else -> null
        }
    }

    private suspend fun read(card: Card, command: String): WorkStatus {
        val result = attack(card, command)
        val dumped = takeFiles(card)
        return when {
            result == null -> WorkStatus.FAILED
            result.stopped -> WorkStatus.STOPPED
            dumped -> WorkStatus.DONE
            else -> WorkStatus.ENDED
        }
    }

    private suspend fun attack(card: Card, command: String) = run(command) { follow(card, it) }

    /** When it returns, [onLine] has seen all lines. */
    private suspend fun run(command: String, onLine: (String) -> Unit): CommandResult? {
        _state.update { it?.copy(status = WorkStatus.RUNNING) }
        val jobs = ConcurrentLinkedQueue<Job>()
        return session.run(command) { line -> jobs += scope.launch(io) { onLine(line) } }.also { jobs.forEach { it.join() } }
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

    private fun hex(card: Card) = hex(card.uid.orEmpty())
    private fun hex(uid: String) = uid.replace(" ", "").uppercase(Locale.ROOT)

    private companion object {
        const val TAG = "CardWork"
        val KEY = Regex("^[0-9A-Fa-f]{12}(?![0-9A-Za-z])", RegexOption.MULTILINE)
    }
}
