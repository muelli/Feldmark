// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import io.github.muelli.feldmark.engine.CommandResult
import io.github.muelli.feldmark.engine.EngineSession
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.parser.AttackStep
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.KeyType
import io.github.muelli.feldmark.parser.Tag
import io.github.muelli.feldmark.parser.WriteMethod
import io.github.muelli.feldmark.store.Action
import io.github.muelli.feldmark.store.Card
import io.github.muelli.feldmark.store.CardKey
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class WorkKind { FIND_KEYS, DUMP, READER, WRITE, EMULATE, ERASE }

/**
 * [ENDED]: the command ended without a dump. [LOCKED_PAGES]: there is a dump, but the card kept some of its pages.
 * [UNCLEAR]: the client contradicts itself about what it read. [CONFIRM]: the work can go on, if the user wants to. [UID_STAYED]: written, but the card answers as before.
 */
enum class WorkStatus {
    CHECKING, RUNNING, DONE, STOPPED, NO_CARD, OTHER_CARD, ENDED, FAILED, LOCKED_PAGES, NO_KEY, NO_PASSWORD, NO_DUMP, UNCLEAR,
    CONFIRM, NOT_WRITABLE, TOO_SMALL, PARTLY, UID_STAYED,
}

/**
 * The card on the antenna that shall be overwritten. [method] is for a MIFARE Classic. [key] opens the card.
 * [dump] is the name of the file that goes on it, and [complete] is false if some of its contents are missing.
 * [finalise]: the card takes its ID only once, and no contents before that.
 */
data class WriteTarget(
    val tag: Tag,
    val method: WriteMethod? = null,
    val key: CardKey? = null,
    val dump: String? = null,
    val complete: Boolean = true,
    val finalise: Boolean = false,
)

data class WorkState(
    val cardId: String,
    val kind: WorkKind,
    val status: WorkStatus = WorkStatus.CHECKING,
    val family: Family = Family.MIFARE_CLASSIC,
    val step: AttackStep? = null,
    val target: Pair<Int, KeyType>? = null,
    /** The known keys that the client tries, and how many it has tried in all rounds. */
    val keys: Int = 0,
    val tried: Int = 0,
    /** The client counts found keys before it names them. It keeps those of the first round, but counts anew in the second. */
    val found: Int = 0,
    /** Keys since the last report that could not be tried, because the card did not answer. */
    val missed: Int = 0,
    /** The card did not answer for a time, so some keys may not have been tried at all. */
    val gaps: Boolean = false,
    /** When the search for keys last went on. */
    val moved: Long = System.nanoTime(),
    val overwrite: WriteTarget? = null,
    /** The numbers of the blocks that are on the card. */
    val written: Set<Int> = emptySet(),
    val blocks: Int = 0,
    val start: Long = System.nanoTime(),
) {
    val running get() = status == WorkStatus.CHECKING || status == WorkStatus.RUNNING
}

/** Ends the work from anywhere in it. */
internal class WorkEnd(val status: WorkStatus) : Exception()

/** Runs one piece of work at a time, and knows how far it is. [home] is the client's folder. */
internal class WorkRunner(
    private val session: EngineSession,
    private val journal: Journal,
    val home: File,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) {
    val state = MutableStateFlow<WorkState?>(null)
    val changed = MutableSharedFlow<String>(extraBufferCapacity = 64)
    private var job: Job? = null

    fun start(card: Card, new: WorkState, what: suspend () -> WorkStatus) {
        if (job?.isActive == true) return
        state.value = new
        val deed = Deed(Action.valueOf(new.kind.name), card, new.overwrite?.tag)
        val kind = "${new.family} ${new.kind}"
        job = scope.launch(io + deed) {
            Log.info(TAG) { "$kind starts" }
            val status = try {
                what()
            } catch (e: WorkEnd) {
                e.status
            } catch (e: Exception) {
                // Files can fail in many ways, and nobody else would catch it.
                Log.error(TAG, e) { "$kind failed" }
                WorkStatus.FAILED
            }
            state.update { it?.copy(status = status) }
            Log.info(TAG) { "$kind: $status" }
            journal.outcome(deed, Journal.words(status))
        }
    }

    /** A short command in between. Null if it could not run. */
    suspend fun quietly(command: String): CommandResult? = session.run(command)

    /** When it returns, [onLine] has seen all lines. */
    suspend fun run(command: String, onLine: (String) -> Unit = {}): CommandResult? {
        state.update { it?.copy(status = WorkStatus.RUNNING) }
        val jobs = ConcurrentLinkedQueue<Job>()
        return session.run(command) { line -> jobs += scope.launch(io) { onLine(line) } }.also { jobs.forEach { it.join() } }
    }

    /** As [quietly], but the work ends if the command could not run or was stopped. */
    suspend fun ask(command: String): CommandResult = quietly(command).orEnd()

    /** As [run], but the work ends if the command could not run or was stopped. */
    suspend fun perform(command: String): CommandResult = run(command).orEnd()

    private fun CommandResult?.orEnd(): CommandResult = when {
        this == null -> throw WorkEnd(WorkStatus.FAILED)
        stopped -> throw WorkEnd(WorkStatus.STOPPED)
        else -> this
    }

    /** It goes on until the user stops it, here or with the button of the Proxmark. */
    suspend fun simulate(command: String): WorkStatus {
        val result = run(command)
        return if (result != null && (result.stopped || result.code == 0)) WorkStatus.DONE else WorkStatus.FAILED
    }

    fun confirm(target: WriteTarget): WorkStatus {
        state.update { it?.copy(overwrite = target) }
        return WorkStatus.CONFIRM
    }

    /** The files hold keys, so they go as soon as the client has read them. */
    suspend fun <T> withFile(name: String, content: ByteArray, use: suspend (path: String) -> T): T {
        home.mkdirs()
        val file = home.resolve(name)
        try {
            file.writeBytes(content)
            return use(file.path)
        } finally {
            file.delete()
        }
    }

    /** The files that the client saves during [work], oldest first. Its names tell little about some cards. */
    suspend fun newFiles(name: Regex, work: suspend () -> Unit): List<File> {
        fun files() = home.listFiles().orEmpty().filter { name.matches(it.name) }.associateWith { it.lastModified() to it.length() }
        val before = files()
        work()
        return files().filter { (file, state) -> before[file] != state }.keys.sortedBy { it.lastModified() }
    }

    private companion object {
        const val TAG = "CardWork"
    }
}

/** What the Proxmark can do with a saved card of one family. */
internal interface FamilyWork {
    suspend fun work(card: Card, kind: WorkKind): WorkStatus

    /** The user agreed to what [WorkRunner.confirm] told. */
    suspend fun confirmed(card: Card, kind: WorkKind, target: WriteTarget): WorkStatus
}
