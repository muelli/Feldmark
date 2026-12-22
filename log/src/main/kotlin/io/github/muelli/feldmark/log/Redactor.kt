// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.log

/**
 * Removes keys, dumps, UIDs and passwords from log text. It prefers to remove too much: every run of
 * four or more hex bytes goes, whatever it means. Decimal card numbers and names stay.
 */
object Redactor {
    private const val MIN_HEX_DIGITS = 8
    private const val MIN_DUMP_GROUPS = 4

    private val ANSI = Regex("\u001B\\[[0-9;]*[A-Za-z]")
    private val FRAME = Regex("(\\d+ bytes: ).*")
    private const val VALUE = "(?:\"[^\"]*\"?|'[^']*'?|\\S+)"

    /** `-k FFFF`, `--key=FFFF`, `--newpwd "two words"`: options of client commands that carry secrets. */
    private val OPTION = Regex(
        "((?<!\\S)(?:-[kp]|--[a-z0-9-]*(?:key|pwd|pass|psk|pin|secret|rpk)[a-z0-9-]*)(?:\\s+|=))$VALUE",
        RegexOption.IGNORE_CASE,
    )
    private val LABELLED = Regex(
        "(\\b(?:pin|passkey|password|passphrase|pwd|psk)\\b\\s*(?:[:=]\\s*|\\s+is\\s+|\\s+))$VALUE",
        RegexOption.IGNORE_CASE,
    )
    private val HEX = Regex("[0-9A-Fa-f]{2,}(?:[ :,\\-]{1,2}(?:0x)?[0-9A-Fa-f]{2,})*")
    private val HEX_GROUP = Regex("(?:0x)?([0-9A-Fa-f]{2,})")
    private val BASE64 = Regex("[A-Za-z0-9+/]{40,}={0,2}")

    fun redact(entry: LogEntry): LogEntry = entry.copy(message = redact(entry.message))

    fun redact(text: String): String = ANSI.replace(text, "").lineSequence().joinToString("\n", transform = ::line)

    private fun line(text: String): String {
        var line = FRAME.replace(text) { it.groupValues[1] + "[redacted]" }
        line = OPTION.replace(line) { it.groupValues[1] + "[redacted]" }
        line = LABELLED.replace(line) { it.groupValues[1] + "[redacted]" }
        line = BASE64.replace(line, "[redacted]")
        return hex(line)
    }

    private fun hex(line: String): String {
        val out = StringBuilder()
        var from = 0
        for (match in HEX.findAll(line)) {
            val groups = HEX_GROUP.findAll(match.value).map { it.groupValues[1].length }.toList()
            val digits = groups.sum()
            if (digits < MIN_HEX_DIGITS) continue
            out.append(line, from, match.range.first).append("[$digits hex digits redacted]")
            from = match.range.last + 1
            // The rest of a dump line repeats the bytes as ASCII.
            if (groups.size >= MIN_DUMP_GROUPS) return out.toString()
        }
        return out.append(line, from, line.length).toString()
    }
}
