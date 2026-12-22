// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.parser

/**
 * What to listen to. [command] records, and [list] shows the record in words. [stops]: the command ends when the
 * user presses Stop. Otherwise it ends on its own ([timed]), or only with the button of the Proxmark.
 */
enum class SniffKind(val command: String, val list: String? = null, val stops: Boolean = false, val timed: Boolean = false) {
    MIFARE_CLASSIC("hf 14a sniff -i", "hf mf list", stops = true),
    ISO14443A("hf 14a sniff -i", "hf 14a list", stops = true),
    ICLASS("hf iclass sniff", "hf iclass list"),
    ISO15693("hf 15 sniff", "hf 15 list"),
    BADGE("lf sniff", "lf search -1", timed = true),
    T5577("lf t55xx sniff", timed = true),
}

/** One message between a reader and a card. [plain] are the bytes without the encryption, if the client knows the key. */
data class SniffedFrame(val fromReader: Boolean, val data: String, val note: String = "", val plain: String? = null)

/** A command that a writer sent to a T5577. */
data class ChipCommand(val mode: String, val password: String?, val data: String?, val block: Int, val page: Int)

object SniffOutput {
    // The client's table is Start | End | Src | Data | CRC | Annotation.
    private const val COLUMNS = 6
    private val KEY = Regex("""\bkey:? ([0-9A-F]{12})\b""")
    private val ICLASS_KEY = Regex("""CHECK \( ([0-9A-F]{16}) \)""")
    private val SPACES = Regex(" {2,}")
    private val CHIP = Regex("""^\[\+] (\S.*?) *\| ([ \[]?[0-9A-F ]*]?) *\| *([0-9A-F]*) *\| +(\d) +\| +(\d) +\|""")

    /** The output of the list commands. A long message, and its decrypted form, have lines of their own. */
    fun frames(lines: List<String>): List<SniffedFrame> {
        val frames = mutableListOf<SniffedFrame>()
        for (line in lines) {
            val cells = line.withoutColours().split("|", limit = COLUMNS)
            if (cells.size < COLUMNS) continue
            val source = cells[2].trim()
            val data = SPACES.replace(cells[3].trim(), " ")
            val note = cells[5].trim()
            val last = frames.lastOrNull()
            when {
                source == "Rdr" || source == "Tag" -> frames += SniffedFrame(source == "Rdr", data, note)
                last == null || cells[0].isNotBlank() -> Unit
                source == "*" -> if (!KEY.containsMatchIn(data)) {
                    frames[frames.lastIndex] = last.copy(plain = join(last.plain, data), note = join(last.note, note))
                }
                source.isEmpty() -> frames[frames.lastIndex] = last.copy(data = join(last.data, data), note = join(last.note, note))
            }
        }
        return frames
    }

    private fun join(first: String?, second: String) = listOfNotNull(first, second).filter { it.isNotEmpty() }.joinToString(" ")

    /** The keys that the reader used, as far as the client knows them or can work them out. */
    fun keys(lines: List<String>): List<String> =
        lines.flatMap { line ->
            val text = line.withoutColours()
            (KEY.findAll(text) + ICLASS_KEY.findAll(text)).map { it.groupValues[1] }
        }.distinct()

    /** The output of `lf t55xx sniff`. Noise can look like a command, so a single line proves little. */
    fun chipCommands(lines: List<String>): List<ChipCommand> = lines.mapNotNull { line ->
        CHIP.find(line.withoutColours())?.destructured?.let { (mode, password, data, block, page) ->
            // In brackets, it is only the other way to read the data.
            val sure = password.trim().takeIf { it.isNotEmpty() && !it.startsWith("[") }
            ChipCommand(mode, sure, data.ifEmpty { null }, block.toInt(), page.toInt())
        }
    }

    /** The password that several commands have in common. */
    fun password(commands: List<ChipCommand>): String? =
        commands.mapNotNull { it.password }.groupingBy { it }.eachCount().filterValues { it > 1 }.maxByOrNull { it.value }?.key
}
