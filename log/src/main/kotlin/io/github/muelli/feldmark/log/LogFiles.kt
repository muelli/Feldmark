// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.log

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream

/**
 * Writes one process's entries to `<process>-<number>.log` in [dir]. A full file is followed by the
 * next number and the oldest is deleted. Nothing is renamed, so another process can read meanwhile.
 */
class RotatingLogFile(
    private val dir: File,
    private val process: String,
    private val maxBytes: Long = 2L * 1024 * 1024,
    private val maxFiles: Int = 20,
) : LogSink, Closeable {
    private var number = 0
    private var size = 0L
    private var out: FileOutputStream? = null

    @Synchronized
    override fun write(entry: LogEntry) {
        val bytes = (entry.toLine() + "\n").toByteArray()
        if (out == null) {
            dir.mkdirs()
            open(LogFiles.of(dir, process).lastOrNull()?.let(LogFiles::number) ?: 1)
        }
        if (size > 0 && size + bytes.size > maxBytes) {
            close()
            open(number + 1)
            LogFiles.of(dir, process).dropLast(maxFiles).forEach { it.delete() }
        }
        // Unbuffered: the line survives when the process is killed.
        out?.write(bytes)
        size += bytes.size
    }

    @Synchronized
    override fun close() {
        out?.close()
        out = null
    }

    private fun open(newNumber: Int) {
        val file = File(dir, LogFiles.name(process, newNumber))
        val cutOff = file.length() > 0 && file.inputStream().use {
            it.skip(file.length() - 1)
            it.read() != '\n'.code
        }
        number = newNumber
        out = FileOutputStream(file, true).also { if (cutOff) it.write('\n'.code) }
        size = file.length()
    }
}

/** Reads the log files of all processes in one folder. */
object LogFiles {
    private val NAME = Regex("([a-z]+)-(\\d+)\\.log")

    internal fun name(process: String, number: Int) = "$process-%06d.log".format(java.util.Locale.ROOT, number)

    internal fun number(file: File): Int = NAME.matchEntire(file.name)!!.groupValues[2].toInt()

    fun processes(dir: File): List<String> =
        dir.list().orEmpty().mapNotNull { NAME.matchEntire(it)?.groupValues?.get(1) }.distinct().sorted()

    /** The files of one process, oldest first. */
    fun of(dir: File, process: String): List<File> = dir.listFiles().orEmpty()
        .filter { NAME.matchEntire(it.name)?.groupValues?.get(1) == process }
        .sortedBy(::number)

    /** Calls [action] with each line of one process, oldest first. */
    fun forEachLine(dir: File, process: String, action: (String) -> Unit) = of(dir, process).forEach { forEachLine(it, action) }

    private fun forEachLine(file: File, action: (String) -> Unit) {
        try {
            file.forEachLine(action = action)
        } catch (_: java.io.FileNotFoundException) {
            // Rotated away between listing and opening.
        }
    }

    /** The newest [limit] entries that [filter] accepts, from all processes, merged by time. Reads no more files than it needs. */
    fun read(dir: File, limit: Int, filter: (LogEntry) -> Boolean = { true }): List<LogEntry> =
        processes(dir).flatMap { process ->
            val newest = ArrayDeque<LogEntry>()
            for (file in of(dir, process).asReversed()) {
                if (newest.size >= limit) break
                val entries = mutableListOf<LogEntry>()
                forEachLine(file) { line -> LogEntry.parse(line)?.takeIf(filter)?.let(entries::add) }
                newest.addAll(0, entries.takeLast(limit - newest.size))
            }
            newest
        }.sortedBy { it.time }.takeLast(limit)
}
