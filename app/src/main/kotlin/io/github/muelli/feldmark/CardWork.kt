// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import io.github.muelli.feldmark.engine.CommandResult
import io.github.muelli.feldmark.engine.EngineSession
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.parser.CardWriter
import io.github.muelli.feldmark.parser.ClassicSize
import io.github.muelli.feldmark.parser.ClientOutput
import io.github.muelli.feldmark.parser.DeviceOutput
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.MifareClassic
import io.github.muelli.feldmark.parser.WriteMethod
import io.github.muelli.feldmark.store.Card
import io.github.muelli.feldmark.store.CardStore
import io.github.muelli.feldmark.store.ClassicImage
import io.github.muelli.feldmark.store.DictionaryStore
import io.github.muelli.feldmark.store.MifareClassicDump
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Long work on a saved card. This class works with a MIFARE Classic, and [families] with the others.
 * It belongs to the app and not to a screen, so it goes on when the user leaves. Each key is saved as soon as
 * the client names it.
 *
 * [home] is the client's folder. [clientKeys] gives the text of its dictionary of that name. [io] must run one
 * thing at a time, in order.
 */
class CardWork(
    private val session: EngineSession,
    journal: Journal,
    private val cards: CardStore,
    private val dictionaries: DictionaryStore,
    private val home: File,
    private val clientKeys: (String) -> String,
    scope: CoroutineScope,
    io: CoroutineDispatcher,
) {
    private val runner = WorkRunner(session, journal, home, scope, io)
    private val _state = runner.state
    private val files = CardFiles(cards, home)
    private val families = mapOf(
        Family.T55XX to T55xxWork(runner, cards, files, ::allKeys),
        Family.ICLASS to IclassWork(runner, cards, files, ::allKeys),
        Family.ISO15693 to Iso15693Work(runner, cards, files),
        Family.ULTRALIGHT to UltralightWork(runner, cards, files),
    )
    private val badges = BadgeWork(runner)

    /** The current work, or the latest. */
    val state: StateFlow<WorkState?> = _state.asStateFlow()

    /** The id of a card with new keys or dumps. */
    val changed: SharedFlow<String> = runner.changed.asSharedFlow()

    private fun family(card: Card): FamilyWork = families[card.family] ?: badges

    fun start(card: Card, kind: WorkKind) = runner.start(card, WorkState(card.id, kind, family = card.family)) {
        when {
            card.family != Family.MIFARE_CLASSIC -> family(card).work(card, kind)
            kind == WorkKind.FIND_KEYS -> findKeys(card)
            kind == WorkKind.DUMP -> dump(card)
            kind == WorkKind.READER -> imitate(card)
            else -> error("needs an image")
        }
    }

    /** Goes on with work of [start] after the user agreed to [target]. */
    fun confirm(card: Card, kind: WorkKind, target: WriteTarget) =
        runner.start(card, WorkState(card.id, kind, family = card.family, overwrite = target)) { family(card).confirmed(card, kind, target) }

    /** Looks at the card on the antenna. If it can take [image], the user has to confirm, and [write] follows. */
    fun prepareWrite(card: Card, image: ClassicImage) = runner.start(card, WorkState(card.id, WorkKind.WRITE)) { findTarget(image) }

    fun write(card: Card, image: ClassicImage, target: WriteTarget) =
        runner.start(card, WorkState(card.id, WorkKind.WRITE, overwrite = target)) { overwrite(image, target) }

    fun emulate(card: Card, image: ClassicImage) = runner.start(card, WorkState(card.id, WorkKind.EMULATE)) { emulate(image) }

    /** "Card written" is about the dump as it was, so it goes when the dump changes. */
    fun forgetResult() = _state.update { it?.takeIf { work -> work.running || work.status == WorkStatus.CONFIRM } }

    /** The user does not want to go on. */
    fun cancelWrite() = _state.update { if (it?.status == WorkStatus.CONFIRM) null else it }

    /** The keys in the user's dictionaries and in the [shipped] one of the client, [bytes] long. The user's come first. */
    private fun allKeys(shipped: String, bytes: Int): List<String> {
        val key = Regex("^[0-9A-Fa-f]{${2 * bytes}}(?![0-9A-Za-z])", RegexOption.MULTILINE)
        val own = dictionaries.list().map { dictionaries.read(it.name).decodeToString() }
        return (own + clientKeys(shipped)).flatMap { text -> key.findAll(text).map { it.value.uppercase() } }.distinct()
    }

    private suspend fun findKeys(card: Card): WorkStatus {
        checkCard(card)?.let { return it }
        // This can take long. The connection may be old, and the battery emptier now.
        if (session.state.value.battery != null) runner.ask(DeviceOutput.STATUS)
        val known = cards.keys(card.id).flatMap { listOfNotNull(it.a, it.b) }
        val all = allKeys("mfc_default_keys.dic", 6)
        // A second search goes on with the attacks soon. Without a known key, there is no file to leave the others out of.
        val skipped = if (known.isEmpty()) emptySet() else cards.tried(card.id)
        Log.info(TAG) { "${all.count { it in skipped }} of ${all.size} keys were tried before" }
        val status = runner.withFile("feldmark.dic", keyList(known + (all - skipped))) {
            read(card, "hf mf autopwn -v -f $it")
        }
        val work = _state.value
        // In the first round, the Proxmark goes on to the next keys if none fits the first sector that is still closed.
        if (work != null && work.keys > 0 && work.tried >= work.keys * MifareClassic.ROUNDS && !work.gaps) cards.addTried(card.id, all)
        return status
    }

    private suspend fun dump(card: Card): WorkStatus {
        checkCard(card)?.let { return it }
        val size = ClassicSize.of(card.type)
        return runner.withFile("feldmark-key.bin", MifareClassicDump.keyFile(cards.keys(card.id), size)) {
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
        val loaded = runner.withFile("feldmark-image.bin", image) { runner.quietly("hf mf eload ${size.option} -f $it") }
        return when {
            loaded == null || loaded.code != 0 -> WorkStatus.FAILED
            loaded.stopped -> WorkStatus.STOPPED
            else -> null
        }
    }

    private suspend fun emulate(image: ClassicImage): WorkStatus {
        load(image.complete(), image.size)?.let { return it }
        val result = runner.run("hf mf sim ${image.size.option} -u ${hex(image.uid)} -i") {} ?: return WorkStatus.FAILED
        // Without a reader attack, the client does not tell the Proxmark to end. Any command does.
        runner.quietly("hw ping")
        return if (result.stopped) WorkStatus.DONE else WorkStatus.FAILED
    }

    private suspend fun findTarget(image: ClassicImage): WorkStatus {
        val result = runner.quietly("hf search") ?: return WorkStatus.FAILED
        if (result.stopped) return WorkStatus.STOPPED
        val tag = ClientOutput.hfSearch(result.lines).tags.firstOrNull() ?: return WorkStatus.NO_CARD
        if (tag.family != Family.MIFARE_CLASSIC) return WorkStatus.NOT_WRITABLE
        if (ClassicSize.of(tag.name).sectors < image.size.sectors) return WorkStatus.TOO_SMALL
        // The client recognises some magic cards only with the default key. The card itself, or a copy, stays writable.
        val method = WriteMethod.of(tag.magic) ?: WriteMethod.ORDINARY.takeIf { tag.id == image.uid } ?: return WorkStatus.NOT_WRITABLE
        Log.info(TAG) { "the card can be written: $method" }
        return runner.confirm(WriteTarget(tag, method))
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
        val result = runner.withFile("feldmark-image.bin", content) { path ->
            when (target.method) {
                WriteMethod.GEN_1A -> loadAll("hf mf cload $option -f $path", needed)
                WriteMethod.GDM -> loadAll("hf mf cload $option --gdm -f $path", needed)
                WriteMethod.GTU -> loadAll("hf mf gload $option -f $path", needed)
                WriteMethod.GEN_3 -> {
                    val first = runner.run("hf mf gen3blk -d ${image.block(0)}") {}
                    if (first == null || first.code != 0 || first.stopped) first else restore(target, image.size, path, needed)
                }
                WriteMethod.GEN_2, WriteMethod.WRITE_ONCE, WriteMethod.ORDINARY, null -> restore(target, image.size, path, needed)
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

    private suspend fun loadAll(command: String, needed: Set<Int>): CommandResult? = runner.run(command) {}?.also { result ->
        if (CardWriter.loaded(result.lines) >= needed.size) _state.update { it?.copy(written = needed) }
    }

    /** Logs in with the keys that the card has now. An unknown one is likely that of a new card. */
    private suspend fun restore(target: WriteTarget, size: ClassicSize, image: String, needed: Set<Int>): CommandResult? {
        val keys = Card.idOf(target.tag)?.let(cards::keys).orEmpty()
        val written = mutableSetOf<Int>()
        val result = runner.withFile("feldmark-key.bin", MifareClassicDump.keyFile(keys, size)) { path ->
            runner.run("hf mf restore ${size.option} --ka -k $path -f $image") { line ->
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
        if (cards.addKeys(id, keys)) runner.changed.tryEmit(id)
    }

    /** Null if [card] is the one on the antenna. The keys of another card must not end up in its folder. */
    private suspend fun checkCard(card: Card): WorkStatus? = checkUid(card.uid)

    private suspend fun checkUid(expected: String?): WorkStatus? {
        val result = runner.quietly("hf 14a reader") ?: return WorkStatus.FAILED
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
        val dumped = files.take(card)
        runner.changed.tryEmit(card.id)
        return when {
            result == null -> WorkStatus.FAILED
            result.stopped -> WorkStatus.STOPPED
            !dumped -> WorkStatus.ENDED
            result.code != 0 || MifareClassic.partial(result.lines) || !hasKeyForEachSector(card) -> WorkStatus.PARTLY
            else -> WorkStatus.DONE
        }
    }

    private fun hasKeyForEachSector(card: Card) =
        cards.keys(card.id).map { it.sector }.containsAll((0 until ClassicSize.of(card.type).sectors).toList())

    private suspend fun attack(card: Card, command: String) = runner.run(command) { follow(card, it) }

    private fun follow(card: Card, line: String) {
        val step = MifareClassic.step(line)
        val target = MifareClassic.target(line)
        // A new step first has no target.
        if (step != null || target != null) _state.update { it?.copy(step = step ?: it.step, target = target, moved = System.nanoTime()) }
        MifareClassic.loaded(line)?.let { more -> _state.update { it?.copy(keys = it.keys + more) } }
        MifareClassic.tried(line)?.let { batch ->
            _state.update { it?.copy(tried = it.tried + batch.keys, found = maxOf(it.found, batch.found), missed = 0, moved = System.nanoTime()) }
        }
        if (MifareClassic.missed(line)) _state.update { it?.copy(missed = it.missed + 1, gaps = true, moved = System.nanoTime()) }
        val keys = MifareClassic.keys(line)
        if (keys.isNotEmpty() && cards.addKeys(card.id, keys)) runner.changed.tryEmit(card.id)
    }

    /**
     * Fetches what the client saved about [card] for commands that the user typed, or for work that outlived the UI.
     * Not while a command runs, as its files may be incomplete. Work that runs fetches its own files, and has to
     * see whether there is a dump.
     */
    fun collect(card: Card) {
        if (!session.state.value.running && _state.value?.running != true) files.take(card)
    }

    private fun hex(card: Card) = hex(card.uid.orEmpty())

    private companion object {
        const val TAG = "CardWork"
    }
}

/** The client wants one key per line. */
internal fun keyList(keys: List<String>): ByteArray = keys.distinct().joinToString("\n", postfix = "\n").encodeToByteArray()

/** As in the names of the client's files. */
internal fun hex(uid: String) = uid.replace(" ", "").uppercase(Locale.ROOT)

/** The files that the client saves in its folder [home]. */
internal class CardFiles(private val cards: CardStore, private val home: File) {

    /** Moves the files about [card] into its folder. True if there was a dump. */
    fun take(card: Card): Boolean {
        val uid = hex(card.uid ?: return false)
        val kind = when (card.family) {
            Family.MIFARE_CLASSIC -> "hf-mfp?"
            Family.ICLASS -> "hf-iclass"
            Family.ISO15693 -> "hf-15"
            Family.ULTRALIGHT -> "hf-mfu"
            else -> return false
        }
        val name = Regex("$kind-$uid-(key|dump)(-\\d{3})?\\.(bin|json)")
        val files = home.listFiles().orEmpty().filter { name.matches(it.name) }.sortedBy { it.lastModified() }
        val (keys, dumps) = files.partition { "-key" in it.name }
        if (card.family == Family.MIFARE_CLASSIC) {
            // The output says more than the key file, so keys from there stay.
            // After those of the size, the client may add a hidden one that has another number on the card.
            val sectors = ClassicSize.of(card.type).sectors
            for (file in keys.filter { it.extension == "bin" }) {
                cards.addKeys(card.id, MifareClassicDump.fromKeyFile(file.readBytes()).filter { it.sector < sectors }, replace = false)
            }
            keys.forEach { it.delete() }
        }
        return keep(card, dumps)
    }

    /** True if there was one among [dumps]. */
    fun keep(card: Card, dumps: List<File>): Boolean {
        // The .json file holds the same as the .bin file next to it. Some cards have no .bin file.
        val binary = dumps.filter { it.extension == "bin" }.map { it.nameWithoutExtension }.toSet()
        val kept = dumps.filter { it.extension == "bin" || it.nameWithoutExtension !in binary }
        kept.forEach { cards.addDump(card.id, it.name, it.readBytes()) }
        dumps.forEach { it.delete() }
        return kept.isNotEmpty()
    }
}
