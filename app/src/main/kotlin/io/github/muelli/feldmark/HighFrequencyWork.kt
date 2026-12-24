// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import io.github.muelli.feldmark.parser.CardOutput
import io.github.muelli.feldmark.parser.ClientOutput
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.MifareClassic
import io.github.muelli.feldmark.parser.Tag
import io.github.muelli.feldmark.store.Card
import io.github.muelli.feldmark.store.CardKey
import io.github.muelli.feldmark.store.CardStore
import io.github.muelli.feldmark.store.Dump
import io.github.muelli.feldmark.store.IclassDump
import io.github.muelli.feldmark.store.Iso15693Dump
import io.github.muelli.feldmark.store.UltralightDump

/** What the 13.56 MHz families have in common: a card has a number, and its newest dump is what goes on another one. */
internal abstract class HighFrequencyWork(
    protected val runner: WorkRunner,
    protected val cards: CardStore,
    private val files: CardFiles,
    private val family: Family,
) : FamilyWork {
    /** The number of the card on the antenna. */
    protected abstract suspend fun number(): String?
    protected abstract fun usable(dump: Dump): Boolean

    protected suspend fun check(expected: String?): WorkStatus? = when (number()) {
        null -> WorkStatus.NO_CARD
        expected -> null
        else -> WorkStatus.OTHER_CARD
    }

    /** Runs [command] if [card] is on the antenna. The dump of another card must not end up in its folder. */
    protected suspend fun read(card: Card, command: String): WorkStatus {
        val result = runner.run(command)
        val dumped = files.take(card)
        runner.changed.tryEmit(card.id)
        return when {
            result == null -> WorkStatus.FAILED
            result.stopped -> WorkStatus.STOPPED
            !dumped -> WorkStatus.ENDED
            CardOutput.partialDump(result.lines) -> WorkStatus.LOCKED_PAGES
            else -> WorkStatus.DONE
        }
    }

    protected fun newest(card: Card): String =
        cards.dumps(card.id).firstOrNull(::usable)?.name ?: throw WorkEnd(WorkStatus.NO_DUMP)

    /** The client wants the name to end as it did. */
    protected suspend fun <T> withDump(card: Card, name: String, use: suspend (path: String) -> T): T =
        runner.withFile("feldmark-dump.${name.substringAfterLast('.')}", cards.readDump(card.id, name), use)

    protected suspend fun findCard(): Tag {
        val tag = ClientOutput.hfSearch(runner.ask(ClientOutput.HF_SEARCH).lines).tags.firstOrNull()
        return (tag ?: throw WorkEnd(WorkStatus.NO_CARD)).takeIf { it.family == family } ?: throw WorkEnd(WorkStatus.NOT_WRITABLE)
    }

    /** Puts the newest dump in the Proxmark and lets it act as the card. */
    protected suspend fun emulate(card: Card, load: String, simulate: String): WorkStatus {
        val loaded = withDump(card, newest(card)) { runner.ask("$load -f $it") }
        return if (loaded.code == 0) runner.simulate(simulate) else WorkStatus.FAILED
    }

    /** After a write. */
    protected suspend fun verify(card: Card): WorkStatus = when (val status = check(card.uid)) {
        null -> WorkStatus.DONE
        WorkStatus.OTHER_CARD -> WorkStatus.UID_STAYED
        else -> status
    }
}

/** An iCLASS has one key for its application. Each card has its own, which the reader derives from a common one. */
internal class IclassWork(
    runner: WorkRunner,
    cards: CardStore,
    files: CardFiles,
    private val dictionary: (name: String, bytes: Int) -> List<String>,
) : HighFrequencyWork(runner, cards, files, Family.ICLASS) {

    override suspend fun number() = CardOutput.csn(runner.ask("hf iclass reader").lines)
    override fun usable(dump: Dump) = IclassDump.isDump(dump.name, dump.size)

    override suspend fun work(card: Card, kind: WorkKind): WorkStatus = when (kind) {
        WorkKind.FIND_KEYS -> check(card.uid) ?: findKey(cards.key(card.id))?.let { key ->
            setKey(card, key)
            dump(card, key)
        } ?: WorkStatus.NO_KEY
        WorkKind.DUMP -> check(card.uid) ?: cards.key(card.id)?.let { dump(card, it) } ?: WorkStatus.NO_KEY
        WorkKind.READER -> attackReader(card)
        WorkKind.WRITE -> prepare(card)
        WorkKind.EMULATE -> emulate(card, "hf iclass eload", "hf iclass sim -t 3")
        WorkKind.ERASE -> error("not for an iCLASS")
    }

    private suspend fun dump(card: Card, key: CardKey) = read(card, "hf iclass dump${options(key)}")

    private fun options(key: CardKey) = " -k ${key.value}" + if (key.elite) ELITE else ""

    private fun setKey(card: Card, key: CardKey) {
        cards.setKey(card.id, key)
        runner.changed.tryEmit(card.id)
    }

    /** Of the card on the antenna. The one that is [likely] comes first. */
    private suspend fun findKey(likely: CardKey?): CardKey? {
        for (elite in listOf(false, true).sortedByDescending { it == likely?.elite }) {
            val shipped = dictionary(if (elite) "iclass_elite_keys.dic" else "iclass_default_keys.dic", 8)
            val keys = listOfNotNull(likely?.takeIf { it.elite == elite }?.value) + shipped
            val result = runner.withFile("feldmark.dic", keyList(keys)) {
                runner.perform("hf iclass chk -f $it" + if (elite) ELITE else "")
            }
            CardOutput.iclassKey(result.lines)?.let { return CardKey(it, elite) }
        }
        return null
    }

    /** The reader talks to a few made-up cards, and its answers give away the site's key. */
    private suspend fun attackReader(card: Card): WorkStatus {
        val found = runner.newFiles(ATTACK_FILE) { runner.perform("hf iclass sim -t 2") }
        val file = found.lastOrNull() ?: return WorkStatus.NO_KEY
        val result = try {
            runner.perform("hf iclass loclass -f ${file.path}")
        } finally {
            found.forEach { it.delete() }
        }
        val key = CardOutput.eliteKey(result.lines) ?: return WorkStatus.NO_KEY
        setKey(card, CardKey(key, elite = true))
        return WorkStatus.DONE
    }

    private suspend fun prepare(card: Card): WorkStatus {
        val dump = newest(card)
        val tag = findCard()
        val own = Card.idOf(tag)?.let(cards::key) ?: cards.key(card.id)
        val key = findKey(own) ?: return WorkStatus.NO_KEY
        return runner.confirm(WriteTarget(tag, key = key, dump = dump))
    }

    override suspend fun confirmed(card: Card, kind: WorkKind, target: WriteTarget): WorkStatus {
        check(target.tag.id)?.let { return it }
        val dump = target.dump!!
        val last = IclassDump.last(cards.readDump(card.id, dump))
        if (last < IclassDump.FIRST) return WorkStatus.NO_DUMP
        val range = "--first ${IclassDump.FIRST} --last $last"
        val result = withDump(card, dump) { runner.perform("hf iclass restore -f $it $range${options(target.key!!)}") }
        return if (result.code == 0) WorkStatus.DONE else WorkStatus.FAILED
    }

    private companion object {
        const val ELITE = " --elite"
        val ATTACK_FILE = Regex("iclass_mac_attack.*\\.bin")
    }
}

/** Vicinity cards, for example ski passes. They need no key. */
internal class Iso15693Work(runner: WorkRunner, cards: CardStore, files: CardFiles) :
    HighFrequencyWork(runner, cards, files, Family.ISO15693) {

    override suspend fun number() = CardOutput.iso15693Uid(runner.ask("hf 15 reader").lines)

    /** The client can only save these cards as .json. */
    override fun usable(dump: Dump) = dump.name.endsWith(".json")

    override suspend fun work(card: Card, kind: WorkKind): WorkStatus = when (kind) {
        WorkKind.DUMP -> check(card.uid) ?: read(card, "hf 15 dump")
        WorkKind.WRITE -> prepare(card)
        WorkKind.EMULATE -> emulate(card, "hf 15 eload", "hf 15 sim")
        else -> error("not for this card")
    }

    private suspend fun prepare(card: Card): WorkStatus {
        val dump = newest(card)
        val tag = findCard()
        val info = info()
        // The client drops what does not fit, and says "Done!".
        if (!fits(card, dump, info)) return WorkStatus.TOO_SMALL
        return runner.confirm(WriteTarget(tag, dump = dump, finalise = unfinished(info)))
    }

    override suspend fun confirmed(card: Card, kind: WorkKind, target: WriteTarget): WorkStatus {
        check(target.tag.id)?.let { return it }
        var info = info()
        // New magic cards can all have the same number.
        if (unfinished(info) != target.finalise) return WorkStatus.OTHER_CARD
        val uid = hex(card.uid.orEmpty())
        // Before the contents: a card that cannot take the number shall stay as it is.
        if (target.tag.id != card.uid && !setUid(uid, target.finalise)) return WorkStatus.NOT_WRITABLE
        if (target.finalise) {
            if (!CardOutput.finalised(runner.perform("hf 15 cfinalize -y").lines)) return WorkStatus.FAILED
            // The contents would break a card that is still unfinished.
            info = info()
            if (unfinished(info)) return WorkStatus.FAILED
        }
        val result = withDump(card, target.dump!!) { runner.perform("hf 15 restore -f $it") }
        return when {
            // A finalised card has another layout than before.
            CardOutput.missedBlocks(result.lines) || !fits(card, target.dump, info) -> WorkStatus.PARTLY
            result.code != 0 -> WorkStatus.FAILED
            else -> verify(card)
        }
    }

    /** There are three kinds of magic cards. The second does not say whether it is one, so it comes last. */
    private suspend fun setUid(uid: String, unfinished: Boolean) =
        (if (unfinished) listOf(" --v3") else listOf("", " --v2")).any { CardOutput.uidSet(runner.perform("hf 15 csetuid -u $uid$it").lines) }

    private suspend fun info() = runner.ask("hf 15 info").lines

    /** True if we cannot know. */
    private fun fits(card: Card, dump: String, info: List<String>): Boolean {
        val room = CardOutput.bytes(info) ?: return true
        return (Iso15693Dump.bytes(cards.readDump(card.id, dump)) ?: 0) <= room
    }

    /**
     * A magic card of the third kind has its settings where others have contents, and a wrong word there breaks it
     * for good. Two blocks tell. Finalising gives it its contents, and fixes its number.
     */
    private suspend fun unfinished(info: List<String>): Boolean {
        val blocks = CardOutput.blocks(info)
        if (blocks != null && blocks <= SETTINGS.keys.max()) return false
        return SETTINGS.all { (block, content) ->
            val lines = runner.ask("hf 15 rdbl -* -b $block").lines
            val found = CardOutput.block(lines)
            // Silence says nothing about the card, and a guess could cost it.
            if (found == null && !CardOutput.refused(lines)) throw WorkEnd(WorkStatus.NO_CARD)
            found == content
        }
    }

    private companion object {
        val SETTINGS = mapOf(20 to "A52B442C", 21 to "21AE9300")
    }
}

/** MIFARE Ultralight and NTAG. Most of them can be read without a password. */
internal class UltralightWork(runner: WorkRunner, cards: CardStore, files: CardFiles) :
    HighFrequencyWork(runner, cards, files, Family.ULTRALIGHT) {

    override suspend fun number() = MifareClassic.uid(runner.ask("hf 14a reader").lines)
    override fun usable(dump: Dump) = UltralightDump.isDump(dump.name, dump.size)

    override suspend fun work(card: Card, kind: WorkKind): WorkStatus = when (kind) {
        WorkKind.DUMP -> check(card.uid) ?: read(card, "hf mfu dump")
        WorkKind.WRITE -> prepare(card)
        WorkKind.EMULATE -> {
            val type = UltralightDump.simulation(cards.readDump(card.id, newest(card)))
            emulate(card, "hf mfu eload", "hf mfu sim -t $type")
        }
        else -> error("not for this card")
    }

    private suspend fun prepare(card: Card): WorkStatus {
        val dump = newest(card)
        val tag = findCard()
        if (tag.magic.isEmpty() && tag.id != card.uid) return WorkStatus.NOT_WRITABLE
        return runner.confirm(WriteTarget(tag, dump = dump, complete = UltralightDump.isComplete(cards.readDump(card.id, dump))))
    }

    override suspend fun confirmed(card: Card, kind: WorkKind, target: WriteTarget): WorkStatus {
        check(target.tag.id)?.let { return it }
        val options = when {
            // These also take the version, the signature and the password.
            target.tag.magic.any { "NTAG21x" in it } -> " -s -e -r"
            target.tag.magic.isNotEmpty() -> " -s"
            else -> ""
        }
        val result = withDump(card, target.dump!!) { runner.perform("hf mfu restore -f $it$options") }
        return when {
            result.code != 0 -> WorkStatus.FAILED
            CardOutput.missedBlocks(result.lines) -> WorkStatus.PARTLY
            else -> verify(card)
        }
    }
}
