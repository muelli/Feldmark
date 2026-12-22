// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import io.github.muelli.feldmark.parser.Badge
import io.github.muelli.feldmark.parser.CardOutput
import io.github.muelli.feldmark.parser.ClientOutput
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.Field
import io.github.muelli.feldmark.parser.Tag
import io.github.muelli.feldmark.store.Card
import io.github.muelli.feldmark.store.CardKey
import io.github.muelli.feldmark.store.CardStore
import io.github.muelli.feldmark.store.T55xxDump

private const val ERASE = "lf t55xx wipe"
private val T55XX = Regex("T55.*")

/** The badge that this card is, for a T5577 or for the Proxmark to imitate. */
internal fun Card.badge(): Badge? = Badge.of(type, uid, details)

/**
 * 125 kHz badges, which hold nothing but a number. A copy goes on a T5577, a chip that can act as most of them.
 * Such chips cannot be told apart, so what one holds before stands for it.
 */
internal class BadgeWork(private val runner: WorkRunner) : FamilyWork {

    override suspend fun work(card: Card, kind: WorkKind): WorkStatus = when (kind) {
        WorkKind.EMULATE -> runner.simulate(badge(card).simulate)
        WorkKind.WRITE, WorkKind.ERASE -> runner.confirm(WriteTarget(findChip()))
        else -> error("a badge has nothing to read")
    }

    override suspend fun confirmed(card: Card, kind: WorkKind, target: WriteTarget): WorkStatus {
        if (Card.idOf(findChip()) != Card.idOf(target.tag)) return WorkStatus.OTHER_CARD
        if (kind == WorkKind.ERASE) {
            if (runner.perform(ERASE).code != 0) return WorkStatus.FAILED
            return if (search().singleOrNull()?.family == Family.T55XX) WorkStatus.DONE else WorkStatus.FAILED
        }
        if (runner.perform(badge(card).clone).code != 0) return WorkStatus.FAILED
        // The chip does not answer a write, so only what it sends now tells whether it worked.
        val now = search()
        return when {
            now.isEmpty() -> WorkStatus.NO_CARD
            now.any { Card.idOf(it) == card.id } -> WorkStatus.DONE
            else -> WorkStatus.UID_STAYED
        }
    }

    private fun badge(card: Card) = requireNotNull(card.badge()) { "the client cannot send this badge" }

    private suspend fun search() = ClientOutput.lfSearch(runner.ask(ClientOutput.LF_SEARCH).lines).tags

    /** Works only on a chip that answers without a password. */
    private suspend fun findChip(): Tag {
        val tag = search().firstOrNull() ?: throw WorkEnd(WorkStatus.NO_CARD)
        val chip = tag.family == Family.T55XX || tag.details.any { it.field == Field.CHIP && T55XX.matches(it.value) }
        return if (chip) tag else throw WorkEnd(WorkStatus.NOT_WRITABLE)
    }
}

/** The memory of a T5577 as a whole. Nothing on the chip says which one it is, so its card is the one that the user opened. */
internal class T55xxWork(
    private val runner: WorkRunner,
    private val cards: CardStore,
    private val files: CardFiles,
    private val dictionary: (name: String, bytes: Int) -> List<String>,
) : FamilyWork {
    private val chip = Tag(Family.T55XX, Family.T55XX.label)

    override suspend fun work(card: Card, kind: WorkKind): WorkStatus = when (kind) {
        WorkKind.DUMP -> dump(card)
        // Asked with a password, a chip without one may take it for a write.
        WorkKind.FIND_KEYS -> if (answers(null)) WorkStatus.NO_PASSWORD else runner.confirm(WriteTarget(chip))
        WorkKind.WRITE -> {
            val dump = cards.dumps(card.id).firstOrNull { it.name.endsWith(".bin") && it.size == T55xxDump.SIZE.toLong() }
            if (dump == null) WorkStatus.NO_DUMP else prepare(card, dump.name)
        }
        WorkKind.ERASE -> prepare(card, null)
        else -> error("not for a T5577")
    }

    private suspend fun prepare(card: Card, dump: String?): WorkStatus {
        val key = cards.key(card.id)
        return if (answers(key)) runner.confirm(WriteTarget(chip, key = key, dump = dump)) else WorkStatus.NO_CARD
    }

    override suspend fun confirmed(card: Card, kind: WorkKind, target: WriteTarget): WorkStatus {
        if (kind == WorkKind.FIND_KEYS) return findPassword(card)
        if (!answers(target.key)) return WorkStatus.NO_CARD
        val password = target.key?.let { " -p ${it.value}" }.orEmpty()
        val dump = target.dump
        if (dump == null) {
            if (runner.perform("$ERASE$password").code != 0 || !answers(null)) return WorkStatus.FAILED
            setKey(card, null)
            return WorkStatus.DONE
        }
        val content = cards.readDump(card.id, dump)
        val result = runner.withFile("feldmark-dump.bin", content) { runner.perform("lf t55xx restore -f $it$password") }
        if (result.code != 0) return WorkStatus.FAILED
        val key = T55xxDump.password(content)?.let(::CardKey)
        // The chip does not answer a write, so read it again.
        if (!answers(key)) return WorkStatus.FAILED
        setKey(card, key)
        val again = read(key)
        val now = again.firstOrNull { it.extension == "bin" }?.readBytes()
        again.forEach { it.delete() }
        return if (now != null && T55xxDump.samePage0(content, now)) WorkStatus.DONE else WorkStatus.PARTLY
    }

    private suspend fun findPassword(card: Card): WorkStatus {
        val passwords = dictionary("t55xx_default_pwds.dic", 4)
        val result = runner.withFile("feldmark.dic", keyList(passwords)) { runner.perform("lf t55xx chk -f $it") }
        val password = CardOutput.password(result.lines) ?: return WorkStatus.NO_KEY
        setKey(card, CardKey(password))
        return dump(card)
    }

    private fun setKey(card: Card, key: CardKey?) {
        cards.setKey(card.id, key)
        runner.changed.tryEmit(card.id)
    }

    /** The client also learns from it how the chip sends. All other commands need that. */
    private suspend fun configuration(key: CardKey?) = CardOutput.configuration(runner.ask("lf t55xx detect${options(key)}").lines)

    private suspend fun answers(key: CardKey?) = configuration(key) != null

    /** The client asks for -o, as the password could harm a chip without one. The user agreed when we looked for it. */
    private fun options(key: CardKey?) = key?.let { " -p ${it.value} -o" }.orEmpty()

    private suspend fun read(key: CardKey?) = runner.newFiles(FILE) { runner.perform("lf t55xx dump${options(key)}") }

    private suspend fun dump(card: Card): WorkStatus {
        val key = cards.key(card.id)
        val configuration = configuration(key) ?: return WorkStatus.NO_CARD
        val dumps = read(key)
        // The client can take all bits for their opposite, and such a dump would ruin the chip that it is written to.
        val content = dumps.firstOrNull { it.extension == "bin" }?.readBytes()
        if (content != null && !content.toHexString(HexFormat.UpperCase).startsWith(configuration)) {
            dumps.forEach { it.delete() }
            return WorkStatus.UNCLEAR
        }
        val kept = files.keep(card, dumps)
        runner.changed.tryEmit(card.id)
        return if (kept) WorkStatus.DONE else WorkStatus.ENDED
    }

    private companion object {
        val FILE = Regex("lf-t55xx.*-dump.*\\.(bin|json)")
    }
}
