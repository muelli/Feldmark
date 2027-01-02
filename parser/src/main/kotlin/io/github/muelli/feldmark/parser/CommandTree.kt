// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.parser

/** [names] are the short and the long form. [value] is the placeholder, or null for a switch. */
data class CommandOption(val names: List<String>, val value: String?, val help: String) {
    val label get() = listOfNotNull(names.last(), value).joinToString(" ")
}

data class Command(val name: String, val help: String, val options: List<CommandOption>)

/** [label] is for the button, and [text] is the whole line after a tap on it. */
data class Completion(val label: String, val text: String)

/** The commands of the client in the app. */
class CommandTree(commands: List<Command>) {
    private val commands = commands.sortedBy { it.name }
    private val byName = commands.associateBy { it.name }

    /** The command that [line] starts with. */
    fun command(line: String): Command? {
        val words = line.trim().split(SPACES)
        return (words.size downTo 1).firstNotNullOfOrNull { byName[words.take(it).joinToString(" ")] }
    }

    /** What can follow in [line], where the cursor is at the end. */
    fun complete(line: String): List<Completion> {
        val typed = line.trimStart().replace(SPACES, " ")
        if (typed.isEmpty()) return emptyList()
        val whole = typed.trimEnd()
        // A whole word needs no space before what follows it.
        val next = whole == typed && commands.any { it.name == whole || it.name.startsWith("$whole ") }
        return (if (next) after("$whole ") else emptyList()) + after(typed)
    }

    private fun after(typed: String): List<Completion> {
        val done = typed.substringBeforeLast(' ', "").let { if (it.isEmpty()) "" else "$it " }
        val part = typed.removePrefix(done)
        val words = commands.filter { it.name.startsWith(typed) }
            .map { it.name.removePrefix(done).substringBefore(' ') }.distinct().filter { it != part }
        return words.map { Completion(it, "$done$it ") } + options(done, part)
    }

    private fun options(done: String, part: String): List<Completion> {
        val command = command(done) ?: return emptyList()
        if (part.isNotEmpty() && !part.startsWith("-")) return emptyList()
        val given = done.removePrefix(command.name).trim().split(' ').filter { it.isNotEmpty() }
        if (command.options.any { given.lastOrNull() in it.names && it.value != null }) return emptyList()
        // A word that is no option belongs to a command that does not exist, or is a value.
        return command.options.filter { option -> option.names.none { it in given } }
            .filter { option -> option.names.any { it.startsWith(part) && it != part } }
            .map { Completion(it.label, "$done${it.names.last()} ") }
    }

    companion object {
        /** The whole path, because R8 moves the class to another package, but not the file. */
        private const val LIST = "/io/github/muelli/feldmark/parser/commands.txt"
        private val SPACES = Regex(" +")
        private val VALUE = Regex("""^(.*?)(?: (<.*))?$""")

        /** The list that `scripts/make-commands.py` made. Reads a file, so not on the main thread. */
        fun load(): CommandTree =
            checkNotNull(CommandTree::class.java.getResourceAsStream(LIST)).bufferedReader().useLines(::parse)

        fun parse(lines: Sequence<String>) = CommandTree(
            lines.filter { !it.startsWith("#") }.map { line ->
                val fields = line.split('\t')
                Command(fields[0], fields.getOrElse(1) { "" }, fields.drop(2).map(::option))
            }.toList(),
        )

        private fun option(field: String): CommandOption {
            val (names, value) = checkNotNull(VALUE.find(field.substringBefore("  "))).destructured
            return CommandOption(names.split(", "), value.ifEmpty { null }, field.substringAfter("  ", ""))
        }
    }
}
