// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.pm3

import io.github.muelli.feldmark.log.Log
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** The result of one client command. [connected] says whether the Proxmark was still there afterwards. */
data class CommandResult(val code: Int, val lines: List<String>, val connected: Boolean = false) {
    val succeeded get() = code == 0

    companion object {
        /** The client's own code for a command that the user stopped (`PM3_EOPABORTED`). */
        const val ABORTED = -5
    }
}

/** A command in the queue. */
class Execution internal constructor(private val client: Pm3Client) : CompletableFuture<CommandResult>() {
    internal var aborted = false

    /** Asks the command to end. One that still waits in the queue never starts. */
    fun abort() = client.abort(this)
}

/**
 * The RRG client. It keeps global state, so there is one per process and all commands run on one thread,
 * in the order in which they arrive. [home] is the folder for the client's own settings and files.
 */
class Pm3Client internal constructor(private val home: File, private val breakAfterMs: Long = 3000, native: () -> Native) {
    private val native by lazy(native)
    private var open = false

    /** The other links write their frames to the log by themselves. */
    @Volatile private var network = false

    // Guards `running` and every `aborted`, so that a stop can never hit the next command.
    private val lock = Any()
    private var running: Execution? = null

    // The client's commands put large buffers on the stack; Java's default of 1 MB is too small.
    private val queue = Executors.newSingleThreadExecutor { Thread(null, it, "pm3", STACK_BYTES) }

    /** Connects to a PM5 in the same Wi-Fi network. [address] is a host name or IPv4 address, with or without port. */
    fun connect(address: String, onLine: (String) -> Unit = {}): Execution {
        val port = tcpPort(address)
        return submit {
            network = true
            run("hw connect -p $port", onLine).also {
                if (it.connected) native.keepAlive().let { count -> Log.debug(TAG) { "keepalive on $count connection(s)" } }
            }
        }
    }

    /** Asks whether the Proxmark is still there, after the commands in the queue. Sends it nothing. */
    fun check(): Execution = submit { CommandResult(0, emptyList(), open && native.isConnected()) }

    /** Connects through a local socket of this app with the abstract name [name]. */
    fun connectSocket(name: String, onLine: (String) -> Unit = {}): Execution {
        require(SOCKET.matches(name)) { "Not a socket name" }
        return submit {
            network = false
            run("hw connect -p socket:$name", onLine)
        }
    }

    /** Runs one command. [onLine] gets each line while the command runs, on a client thread. */
    fun execute(command: String, onLine: (String) -> Unit = {}): Execution = submit { run(command, onLine) }

    /** Closes the connection after the commands in the queue. */
    fun close(): Execution = submit {
        if (open) native.close()
        open = false
        CommandResult(0, emptyList())
    }

    internal fun abort(execution: Execution) = synchronized(lock) {
        Log.debug(TAG) { "abort, running: ${running === execution}" }
        if (!execution.aborted && running === execution) {
            native.setAborting(true)
            thread(name = "pm3-break", isDaemon = true) { breakUntilEnd(execution) }
        }
        execution.aborted = true
    }

    /**
     * The client looks for a stop only after 2 s without a packet from the Proxmark. While a card is out of reach, the
     * firmware prints a line for every key, so that never happens. Each step of the client needs a break of its own.
     */
    private fun breakUntilEnd(execution: Execution) {
        while (true) {
            Thread.sleep(breakAfterMs)
            synchronized(lock) {
                if (running !== execution) return
                Log.debug(TAG) { "still running after the abort, break" }
                native.breakLoop()
            }
        }
    }

    private fun submit(block: () -> CommandResult): Execution {
        val execution = Execution(this)
        queue.execute {
            val start = synchronized(lock) {
                if (!execution.aborted) {
                    running = execution
                    native.setAborting(false)
                }
                !execution.aborted
            }
            try {
                val result = if (start) block() else CommandResult(CommandResult.ABORTED, emptyList(), open && native.isConnected())
                synchronized(lock) { running = null }
                execution.complete(result)
            } catch (e: Exception) {
                Log.error(TAG, e) { "the client failed" }
                synchronized(lock) { running = null }
                execution.completeExceptionally(e)
            }
        }
        return execution
    }

    private fun run(command: String, onLine: (String) -> Unit): CommandResult {
        if (!open) {
            home.mkdirs()
            open = native.open(home.path.encodeToByteArray()) { sent, bytes -> if (network) Log.frame("Wifi", if (sent) "tx" else "rx", bytes) }
            check(open) { "The client did not start" }
            Log.debug(TAG) { "client started" }
        }
        Log.trace(TAG) { "command: $command" }
        val start = System.nanoTime()
        val lines = mutableListOf<String>()
        val assembler = LineAssembler { line ->
            Log.trace(TAG) { "output: $line" }
            synchronized(lines) { lines += line }
            onLine(line)
        }
        val code = native.run(command.encodeToByteArray()) { assembler.add(it.decodeToString()) }
        assembler.end()
        val connected = native.isConnected()
        Log.trace(TAG) { "exit code $code after ${(System.nanoTime() - start) / 1_000_000} ms, connected: $connected" }
        return CommandResult(code, synchronized(lines) { lines.toList() }, connected)
    }

    companion object {
        private const val TAG = "Client"
        private const val STACK_BYTES = 8L * 1024 * 1024
        private val ADDRESS = Regex("[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?(:[0-9]{1,5})?")
        private val SOCKET = Regex("[0-9a-f]{32}")
        private var instance: Pm3Client? = null

        /** The client of this process. The first call sets the folder. */
        @Synchronized
        fun get(home: File): Pm3Client = instance ?: Pm3Client(home) { NativeClient }.also { instance = it }

        fun isAddress(text: String) = ADDRESS.matches(text)

        /** The client's name for a TCP port. It uses 18888 if the address has no port. */
        internal fun tcpPort(address: String): String {
            require(isAddress(address)) { "Not a host name or IPv4 address" }
            val host = address.substringBefore(':')
            return "tcp:${longForm(host)}${address.removePrefix(host)}"
        }

        /**
         * Android's resolver does not know the short forms of IPv4 addresses, such as 127.1 for 127.0.0.1: the last
         * number fills all the bytes that are left. Numbers with a leading zero stay, as some take them for octal.
         */
        private fun longForm(host: String): String {
            val parts = host.split('.')
            val numbers = parts.map { part -> part.takeUnless { it.length > 1 && it[0] == '0' }?.toLongOrNull() ?: return host }
            val left = 5 - parts.size
            if (parts.size !in 2..3 || numbers.dropLast(1).any { it > 255 } || numbers.last() >= 1L shl (8 * left)) return host
            val rest = (left - 1 downTo 0).map { numbers.last() shr (8 * it) and 255 }
            return (numbers.dropLast(1) + rest).joinToString(".")
        }
    }
}
