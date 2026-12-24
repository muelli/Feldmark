// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.engine

import android.os.RemoteException
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.parser.DeviceOutput
import io.github.muelli.feldmark.parser.FirmwareMatch
import java.time.Duration
import java.time.Instant
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class Link { NONE, CONNECTING, RECONNECTING, CONNECTED, FAILED, NOT_PAIRED, LOST }

data class EngineState(
    val link: Link = Link.NONE,
    val address: String? = null,
    val running: Boolean = false,
    /** The user pressed Stop, and the command has not ended yet. */
    val stopping: Boolean = false,
    /** The latest output of all commands, each after a line with the command itself. */
    val console: List<String> = emptyList(),
    /** Where in [console] the output of the latest command starts. */
    val start: Int = 0,
    /** The latest command ended with an error, and not because of Stop. */
    val failed: Boolean = false,
    /** Null until the Proxmark of this connection has said. */
    val firmware: FirmwareMatch? = null,
    /** What the Proxmark of this connection last said. Null also means that it has none. */
    val battery: String? = null,
) {
    val lowBattery: Int? get() = DeviceOutput.lowBattery(battery)
    val hotBattery: Int? get() = DeviceOutput.hotBattery(battery)
    val lines: List<String> get() = console.drop(start)

    /** Without the oldest lines if there are too many. */
    internal fun plus(line: String): EngineState {
        val extra = (console.size + 1 - MAX_LINES).coerceAtLeast(0)
        return copy(console = console.drop(extra) + line, start = (start - extra).coerceAtLeast(0))
    }

    internal fun newCommand(command: String) = plus("$PROMPT$command").let { it.copy(start = it.console.size, failed = false) }

    companion object {
        const val PROMPT = "pm5 --> "
        const val MAX_LINES = 2000
    }
}

/** What a command left behind. [stopped]: the user pressed Stop, so the output may be incomplete. */
data class CommandResult(val lines: List<String>, val code: Int, val stopped: Boolean)

/** Travels with a coroutine, and tells [EngineSession.onEnd] what its commands are for. */
abstract class Purpose : AbstractCoroutineContextElement(Purpose) {
    companion object Key : CoroutineContext.Key<Purpose>
}

/** A command that is over. [result] is null if the engine ended first. [purpose] is null if the user typed it. */
class EndedCommand(
    val text: String,
    val start: Instant,
    val duration: Duration,
    val result: CommandResult?,
    val connected: Boolean,
    val purpose: Purpose?,
)

/**
 * The UI's side of the engine: connection state, the running command and its output. It outlives the
 * engine process, and connects again once if that process dies while a Proxmark is connected.
 */
class EngineSession(private val host: Host) {
    interface Host {
        /** Starts the engine process; [attach] follows. False if Android refuses. */
        fun start(): Boolean
        fun kill(pid: Int)
    }

    private val _state = MutableStateFlow(EngineState())
    val state: StateFlow<EngineState> = _state.asStateFlow()

    private var engine: IEngine? = null
    private var pid = 0
    private var running = 0L
    private var lastId = 0L

    /** Waits for the end of the running command. */
    private var waiting: CompletableDeferred<CommandResult?>? = null
    private var onLine: (String) -> Unit = {}

    private class Sent(val text: String, val purpose: Purpose?) {
        val start: Instant = Instant.now()
        val clock = System.nanoTime()
    }
    private var sent: Sent? = null

    /** Hears of the end of every command. Must not block, and must not call the session. */
    @Volatile
    var onEnd: (EndedCommand) -> Unit = {}

    /** What to ask a new Proxmark next. */
    private var questions = emptyList<String>()

    /** The address to connect to as soon as there is an engine. */
    private var wanted: String? = null

    private val listener = object : IEngineListener.Stub() {
        override fun onLine(id: Long, line: String) = output(id, line)
        override fun onFinished(id: Long, code: Int, connected: Boolean) = finished(id, code, connected)
        override fun onShutdown(lost: Boolean) = shutdown(lost)
    }

    @Synchronized
    fun attach(engine: IEngine) = remote {
        this.engine = engine
        pid = engine.pid()
        engine.addListener(listener)
        val address = engine.address()
        Log.info(TAG) { "engine $pid attached, connected to $address, wanted $wanted" }
        when {
            wanted != null -> sendConnect()
            address != null -> {
                running = engine.pending()
                lastId = running
                _state.update { it.copy(link = Link.CONNECTED, address = address, running = running != 0L) }
            }
        }
    }

    /** The engine process ended. */
    @Synchronized
    fun detach() {
        val before = _state.value
        Log.info(TAG) { "engine $pid gone, link ${before.link}, command ${before.running}" }
        engine = null
        running = 0
        // Before the new connection, which is a command too.
        tellEnd(null)
        _state.update { it.copy(running = false, stopping = false) }
        when {
            before.link == Link.CONNECTED -> start(before.address, Link.RECONNECTING)
            // The request came while the old engine was ending.
            wanted != null -> start(wanted, before.link)
            before.link == Link.CONNECTING || before.link == Link.RECONNECTING -> _state.update { it.copy(link = Link.FAILED) }
        }
        release(null)
    }

    @Synchronized
    fun connect(address: String) {
        _state.update { it.newCommand("connect $address").copy(firmware = null, battery = null) }
        start(address, Link.CONNECTING)
    }

    private fun start(address: String?, link: Link) {
        wanted = address
        _state.update { it.copy(link = link, address = address) }
        if (!host.start()) {
            wanted = null
            _state.update { it.copy(link = Link.FAILED) }
        } else if (engine != null) {
            sendConnect()
        }
    }

    private fun sendConnect() {
        val address = wanted ?: return
        wanted = null
        send("connect $address") { id -> connect(id, address) }
    }

    /** False if there is no connection or another command runs. */
    @Synchronized
    fun execute(command: String): Boolean = execute(command, null)

    private fun execute(command: String, purpose: Purpose?): Boolean {
        if (_state.value.link != Link.CONNECTED || running != 0L) {
            // Not the command itself: it can have a password.
            Log.debug(TAG) { "ignored a command: link ${_state.value.link}, running command $running" }
            return false
        }
        _state.update { it.newCommand(command) }
        send(command, purpose) { id -> execute(id, command) }
        return true
    }

    fun clearConsole() = _state.update { it.copy(console = emptyList(), start = 0) }

    /**
     * Runs a command to its end. Null if it did not start, or if the engine ended first. [onLine] gets each line
     * at once and in order, on any thread. It must not block.
     */
    suspend fun run(command: String, onLine: (String) -> Unit = {}): CommandResult? {
        val result = CompletableDeferred<CommandResult?>()
        val purpose = currentCoroutineContext()[Purpose]
        synchronized(this) {
            if (!execute(command, purpose)) return null
            waiting = result
            this.onLine = onLine
        }
        return result.await()
    }

    private fun tellEnd(result: CommandResult?) {
        val command = sent ?: return
        sent = null
        val duration = Duration.ofNanos(System.nanoTime() - command.clock)
        val connected = result != null && _state.value.link == Link.CONNECTED
        onEnd(EndedCommand(command.text, command.start, duration, result, connected, command.purpose))
    }

    /** The last step of every end, because the next command may start before this returns. */
    private fun reportEnd(result: CommandResult?) {
        tellEnd(result)
        release(result)
    }

    private fun release(result: CommandResult?) {
        val command = waiting
        waiting = null
        onLine = {}
        if (result == null || result.stopped) questions = emptyList()
        command?.complete(result)
    }

    private fun send(text: String, purpose: Purpose? = null, what: IEngine.(id: Long) -> Unit) = remote {
        sent = Sent(text, purpose)
        val id = ++lastId
        running = id
        _state.update { it.copy(running = true, stopping = false) }
        engine?.what(id)
    }

    @Synchronized
    private fun output(id: Long, line: String) {
        if (id != running) return
        _state.update { it.plus(line) }
        onLine(line)
    }

    /** The first call asks the command to end. The second ends the engine process. */
    @Synchronized
    fun stop() {
        if (running == 0L) return
        val force = _state.value.stopping
        Log.info(TAG) { "stop command $running, force: $force" }
        _state.update { it.copy(stopping = true) }
        if (force) host.kill(pid) else remote { engine?.abort(running) }
    }

    @Synchronized
    fun disconnect() {
        Log.info(TAG) { "disconnect" }
        remote { engine?.shutdown() }
        engine = null
        wanted = null
        running = 0
        _state.update { it.copy(link = Link.NONE, running = false, stopping = false) }
        reportEnd(null)
    }

    @Synchronized
    private fun finished(id: Long, code: Int, connected: Boolean) {
        Log.debug(TAG) { "command $id finished: $code, connected: $connected" }
        if (id != running) return
        running = 0
        val result = _state.value.run { CommandResult(lines, code, stopping) }
        val before = _state.value.link
        val connecting = before == Link.CONNECTING || before == Link.RECONNECTING
        if (before == Link.CONNECTING) questions = listOf(DeviceOutput.VERSION, DeviceOutput.STATUS)
        val question = questions.firstOrNull().takeIf { connected && !result.stopped }
        questions = questions.drop(1)
        val firmware = if (sent?.text == DeviceOutput.VERSION) DeviceOutput.firmwareMatch(result.lines) else null
        if (firmware != null) Log.info(TAG) { "firmware against the client: $firmware" }
        val battery = if (sent?.text == DeviceOutput.STATUS) DeviceOutput.battery(result.lines) else null
        _state.update {
            it.copy(
                running = question != null,
                firmware = firmware ?: it.firmware,
                battery = battery ?: it.battery,
                stopping = false,
                failed = result.code != 0 && !result.stopped,
                link = when {
                    connected -> Link.CONNECTED
                    connecting -> if (code == IEngineListener.NOT_PAIRED) Link.NOT_PAIRED else Link.FAILED
                    else -> Link.LOST
                },
            )
        }
        reportEnd(result)
        if (question != null) {
            _state.update { it.newCommand(question) }
            send(question) { next -> execute(next, question) }
        }
    }

    /** The engine is ending, so it takes no more commands. */
    @Synchronized
    private fun shutdown(lost: Boolean) {
        // A connection request that crossed this message goes to the next engine.
        if (running != 0L && _state.value.link == Link.CONNECTING) wanted = _state.value.address
        engine = null
        running = 0
        _state.update {
            val link = if (it.link != Link.CONNECTED) it.link else if (lost) Link.LOST else Link.NONE
            it.copy(running = false, stopping = false, link = link)
        }
        reportEnd(null)
    }

    private fun remote(what: () -> Unit) {
        try {
            what()
        } catch (e: RemoteException) {
            // `detach` follows.
            Log.warn(TAG) { "the engine does not answer: $e" }
        }
    }

    private companion object {
        const val TAG = "EngineSession"
    }
}
