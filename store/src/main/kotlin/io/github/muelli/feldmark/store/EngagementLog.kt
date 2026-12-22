// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.log.Redactor
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeParseException

enum class Action { CONNECT, COMMAND, IDENTIFY, FIND_KEYS, DUMP, READER, WRITE, EMULATE, ERASE, SNIFF, DEVICE }

/**
 * One line of the engagement log: a client command, or the outcome of an action if [command] is empty.
 * [card] is the saved card that it was for, and [target] what was on the antenna, if that is known.
 */
data class Engagement(
    val time: Instant,
    val action: Action,
    val card: String = "",
    val cardName: String = "",
    val target: String = "",
    val command: String = "",
    val result: String = "",
    val duration: Duration = Duration.ZERO,
)

/** What was done, when, and to which card. One line per entry in one file, the oldest first. Call it off the main thread. */
class EngagementLog(private val file: File) {

    fun append(entry: Engagement) {
        file.parentFile?.mkdirs()
        val fields = with(entry) { listOf("$time", action.name, card, cardName, target, command, result, "${duration.toMillis()}") }
        file.appendText(fields.joinToString("\t", postfix = "\n", transform = ::escape))
    }

    /** A line that a crash cut off is left out. */
    fun list(): List<Engagement> = if (file.exists()) file.readLines().mapNotNull(::parse) else emptyList()

    fun delete() {
        file.delete()
        Log.info(TAG) { "the engagement log was deleted" }
    }

    private fun parse(line: String): Engagement? {
        val fields = line.split('\t').map(::unescape)
        if (fields.size != FIELDS) return null
        return try {
            Engagement(
                Instant.parse(fields[0]), Action.valueOf(fields[1]), fields[2], fields[3], fields[4], fields[5], fields[6],
                Duration.ofMillis(fields[7].toLong()),
            )
        } catch (_: DateTimeParseException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun escape(text: String) = text.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

    private fun unescape(text: String) = ESCAPED.replace(text) {
        when (it.value[1]) {
            't' -> "\t"
            'n' -> "\n"
            'r' -> "\r"
            else -> it.value.drop(1)
        }
    }

    private companion object {
        const val TAG = "EngagementLog"
        const val FIELDS = 8
        val ESCAPED = Regex("""\\.""")
    }
}

/** The log as a file for others. [redact] takes keys and card contents out of the commands. The numbers of the cards stay. */
enum class EngagementFormat(val extension: String, private val write: (List<List<Pair<String, String>>>) -> String) {
    CSV("csv", ::csv),
    JSON("json", ::json);

    fun export(entries: List<Engagement>, redact: Boolean): ByteArray = write(entries.map { fields(it, redact) }).encodeToByteArray()
}

private fun fields(entry: Engagement, redact: Boolean) = with(entry) {
    listOf(
        "time" to "$time",
        "action" to action.name.lowercase(),
        "card" to card,
        "card_name" to cardName,
        "target" to target,
        "command" to if (redact) Redactor.redact(command) else command,
        "result" to if (redact) Redactor.redact(result) else result,
        "milliseconds" to "${duration.toMillis()}",
    )
}

private val COLUMNS = fields(Engagement(Instant.EPOCH, Action.COMMAND), redact = false).map { it.first }

/** As in RFC 4180. A spreadsheet would run a cell that starts like a formula, so such a cell gets an apostrophe. */
private fun csv(rows: List<List<Pair<String, String>>>): String {
    fun cell(text: String): String {
        val safe = if (text.firstOrNull() in FORMULA) "'$text" else text
        return if (safe.any { it in "\",\r\n" }) "\"${safe.replace("\"", "\"\"")}\"" else safe
    }
    return (listOf(COLUMNS) + rows.map { row -> row.map { it.second } })
        .joinToString("") { row -> row.joinToString(",", postfix = "\r\n", transform = ::cell) }
}

private val FORMULA = setOf('=', '+', '-', '@', '\t', '\r')

private fun json(rows: List<List<Pair<String, String>>>): String {
    fun text(value: String) = value.asSequence().joinToString("", "\"", "\"") {
        when {
            it == '"' || it == '\\' -> "\\$it"
            it < ' ' -> "\\u%04x".format(it.code)
            else -> "$it"
        }
    }
    return rows.joinToString(",\n", "[\n", "\n]\n") { row ->
        row.joinToString(", ", "  {", "}") { (name, value) -> "${text(name)}: ${if (name == "milliseconds") value else text(value)}" }
    }
}
