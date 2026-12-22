// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.log

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

enum class LogLevel(val letter: Char) { TRACE('T'), DEBUG('D'), INFO('I'), WARN('W'), ERROR('E') }

/** One log message. [process] is `ui` or `engine`. */
data class LogEntry(
    val time: Instant,
    val level: LogLevel,
    val process: String,
    val thread: String,
    val tag: String,
    val message: String,
) {
    /** One line of a log file: tab-separated, time in UTC, line breaks and tabs escaped. */
    fun toLine(): String = listOf(TIME.format(time), level.letter.toString(), process, thread, tag, message)
        .joinToString("\t") { escape(it) }

    companion object {
        private val TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSX", Locale.ROOT)
            .withZone(ZoneOffset.UTC)

        /** Null for anything that is not a complete line, such as one cut off when the process was killed. */
        fun parse(line: String): LogEntry? {
            val fields = line.split('\t').map(::unescape)
            if (fields.size != 6) return null
            val time = try {
                Instant.from(TIME.parse(fields[0]))
            } catch (_: DateTimeParseException) {
                return null
            }
            val level = LogLevel.entries.firstOrNull { it.letter.toString() == fields[1] } ?: return null
            return LogEntry(time, level, fields[2], fields[3], fields[4], fields[5])
        }

        private fun escape(text: String) = text
            .replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

        private fun unescape(text: String): String {
            if ('\\' !in text) return text
            val out = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                val c = text[i++]
                if (c != '\\' || i == text.length) {
                    out.append(c)
                    continue
                }
                when (val escaped = text[i++]) {
                    't' -> out.append('\t')
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    else -> out.append(escaped)
                }
            }
            return out.toString()
        }
    }
}
