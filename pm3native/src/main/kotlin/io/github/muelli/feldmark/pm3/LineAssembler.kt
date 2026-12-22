// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.pm3

/**
 * Turns the client's output into lines without colour codes. A progress update starts with a carriage
 * return and has no line end; each one becomes a line of its own.
 */
internal class LineAssembler(private val onLine: (String) -> Unit) {
    private val pending = StringBuilder()

    @Synchronized
    fun add(text: String) {
        for (c in text) {
            if (c == '\n' || c == '\r') flush(keepEmpty = c == '\n') else pending.append(c)
        }
    }

    @Synchronized
    fun end() = flush(keepEmpty = false)

    private fun flush(keepEmpty: Boolean) {
        val line = COLOUR.replace(pending, "").trimEnd()
        pending.clear()
        if (keepEmpty || line.isNotEmpty()) onLine(line)
    }

    private companion object {
        val COLOUR = Regex("\u001B\\[[0-9;]*m")
    }
}
