// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.log

import java.time.Instant
import java.time.temporal.ChronoUnit

/** Receives every entry that passes the level. Called on the logging thread. */
fun interface LogSink {
    fun write(entry: LogEntry)
}

/**
 * The logging facade for all modules. Messages are lambdas: below the level they are never built.
 * An entry may hold UIDs, keys and dumps. A sink outside the app's own files must use [Redactor].
 */
object Log {
    @Volatile
    var level: LogLevel = LogLevel.INFO

    @Volatile
    private var process = "ui"

    @Volatile
    private var sinks = emptyList<LogSink>()

    /** Call once per process, as early as possible. */
    fun install(process: String, level: LogLevel, sinks: List<LogSink>) {
        this.process = process
        this.level = level
        this.sinks = sinks.toList()
    }

    inline fun trace(tag: String, message: () -> String) = log(LogLevel.TRACE, tag, null, message)
    inline fun debug(tag: String, message: () -> String) = log(LogLevel.DEBUG, tag, null, message)
    inline fun info(tag: String, message: () -> String) = log(LogLevel.INFO, tag, null, message)
    inline fun warn(tag: String, error: Throwable? = null, message: () -> String) =
        log(LogLevel.WARN, tag, error, message)
    inline fun error(tag: String, error: Throwable? = null, message: () -> String) =
        log(LogLevel.ERROR, tag, error, message)

    /** One transport frame as a hex dump, for example `tx 3 bytes: 04 A1 B2`. */
    fun frame(tag: String, direction: String, bytes: ByteArray) = trace(tag) {
        "$direction ${bytes.size} bytes: " + bytes.toHexString(FRAME)
    }

    inline fun log(level: LogLevel, tag: String, error: Throwable?, message: () -> String) {
        if (level >= this.level) write(level, tag, message(), error)
    }

    @PublishedApi
    internal fun write(level: LogLevel, tag: String, message: String, error: Throwable?) {
        val text = if (error == null) message else message + "\n" + error.stackTraceToString().trimEnd()
        val now = Instant.now().truncatedTo(ChronoUnit.MILLIS)
        val entry = LogEntry(now, level, process, Thread.currentThread().name, tag, text)
        for (sink in sinks) {
            // A full disk must not take the app down.
            try {
                sink.write(entry)
            } catch (_: Exception) {
            }
        }
    }

    private val FRAME = HexFormat {
        upperCase = true
        bytes { byteSeparator = " " }
    }
}
