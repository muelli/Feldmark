// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.pm3

import io.github.muelli.feldmark.log.Log
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** The result of one client command. */
data class CommandResult(val code: Int, val lines: List<String>) {
    val succeeded get() = code == 0
}

/**
 * The RRG client. It keeps global state, so there is one per process and all commands run on one thread.
 * [home] is the folder for the client's own settings and files.
 */
class Pm3Client private constructor(private val home: File) {
    private var open = false

    // The client's commands put large buffers on the stack; Java's default of 1 MB is too small.
    private val thread = Executors.newSingleThreadExecutor { Thread(null, it, "pm3", STACK_BYTES) }

    /** Connects to a PM5 in the same Wi-Fi network. [address] is a host name or IPv4 address, with or without port. */
    fun connect(address: String): Future<Boolean> {
        val port = tcpPort(address)
        return thread.submit<Boolean> {
            run("hw connect -p $port") {}
            NativeClient.isConnected().also { Log.info(TAG) { "connected: $it" } }
        }
    }

    /** Runs one command. [onLine] gets each line while the command runs, on a client thread. */
    fun execute(command: String, onLine: (String) -> Unit = {}): Future<CommandResult> =
        thread.submit<CommandResult> { run(command, onLine) }

    private fun run(command: String, onLine: (String) -> Unit): CommandResult {
        if (!open) {
            home.mkdirs()
            open = NativeClient.open(home.path.encodeToByteArray())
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
        val code = NativeClient.run(command.encodeToByteArray()) { assembler.add(it.decodeToString()) }
        assembler.end()
        Log.trace(TAG) { "exit code $code after ${(System.nanoTime() - start) / 1_000_000} ms" }
        return CommandResult(code, synchronized(lines) { lines.toList() })
    }

    companion object {
        private const val TAG = "Client"
        private const val STACK_BYTES = 8L * 1024 * 1024
        private val ADDRESS = Regex("[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?(:[0-9]{1,5})?")
        private var instance: Pm3Client? = null

        /** The client of this process. The first call sets the folder. */
        @Synchronized
        fun get(home: File): Pm3Client = instance ?: Pm3Client(home).also { instance = it }

        fun isAddress(text: String) = ADDRESS.matches(text)

        /** The client's name for a TCP port. It uses 18888 if the address has no port. */
        internal fun tcpPort(address: String): String {
            require(isAddress(address)) { "Not a host name or IPv4 address" }
            return "tcp:$address"
        }
    }
}
