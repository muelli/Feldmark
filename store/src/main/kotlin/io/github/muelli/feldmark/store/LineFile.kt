// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

import java.io.File

/** A short list of lines, the newest first and each of them once. [initial] is the list until the first change. */
class LineFile(private val file: File, private val initial: List<String> = emptyList(), private val max: Int = 200) {

    fun list(): List<String> = if (file.exists()) file.readLines().filter { it.isNotBlank() } else initial

    fun add(line: String) = save((listOf(line) + (list() - line)).take(max))

    fun remove(line: String) = save(list() - line)

    fun clear() = save(emptyList())

    private fun save(lines: List<String>): List<String> {
        file.parentFile?.mkdirs()
        file.replaceContent(lines.joinToString("") { "$it\n" }.encodeToByteArray())
        return lines
    }
}
