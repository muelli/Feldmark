// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.parser

/** A 125 kHz badge that only sends its number. [clone] writes that number to a T5577, and [simulate] sends it. */
data class Badge(val clone: String, val simulate: String) {

    companion object {
        /** By the client's name for the tag. These take back the raw data that the search prints. */
        private val RAW = mapOf(
            "HID Prox" to "hid", "Indala" to "indala", "IO Prox" to "io", "KERI" to "keri", "Paradox" to "paradox",
            "GALLAGHER" to "gallagher", "Pyramid" to "pyramid", "Securakey" to "securakey", "PAC/Stanley" to "pac", "Idteck" to "idteck",
        )

        /** Those of a badge that a copy needs. */
        val FIELDS = listOf(Field.FORMAT, Field.FACILITY_CODE, Field.CARD_NUMBER, Field.RAW)

        private val HEX = Regex("[0-9A-Fa-f]+")
        private val AWID_FORMATS = listOf("26", "34", "37", "40", "50")

        /** Null if the client cannot send this tag again, or if we do not know enough about it. */
        fun of(name: String, id: String?, details: List<Detail>): Badge? {
            fun value(field: Field) = details.firstOrNull { it.field == field }?.value
            fun command(kind: String, options: String) = Badge("lf $kind clone $options", "lf $kind sim $options")
            fun hex(text: String?) = text?.replace(" ", "")?.takeIf(HEX::matches)
            val format = value(Field.FORMAT)
            val facility = value(Field.FACILITY_CODE)?.toLongOrNull()
            val number = value(Field.CARD_NUMBER)?.toLongOrNull()
            return when (name) {
                "EM410x" -> hex(id)?.takeIf { it.length == 10 }?.let { command("em 410x", "--id $it") }
                "Viking" -> hex(id)?.takeIf { it.length == 8 }?.let { command("viking", "--cn $it") }
                "AWID" -> if (format !in AWID_FORMATS || facility == null || number == null) null else {
                    command("awid", "--fmt $format --fc $facility --cn $number")
                }
                else -> RAW[name]?.let { kind -> hex(value(Field.RAW))?.let { command(kind, "-r $it") } }
            }
        }
    }
}

/** Readers for the output of the commands that read and write whole cards. */
object CardOutput {
    private val CSN = Regex("""CSN: ((?:[0-9A-F]{2} ?){8})""")
    private val UID_15 = Regex("""UID\.+ ((?:[0-9A-F]{2} ?){8})""")
    private val KEY = Regex("""Found valid key ((?:[0-9A-F]{2} ?){8})""")
    private val ELITE_KEY = Regex("""iCLASS format\.+ ([0-9A-F]{16})""")
    private val PASSWORD = Regex("""found valid password: \[ ([0-9A-F]{8}) ]""")
    private val CONFIGURATION = Regex("""Block0\.+ ([0-9A-F]{8})""")

    private val BLOCK = Regex("""^\[=] ((?:[0-9A-F]{2} )+)\| *(?:\d+|-) *\|""")
    private val BLOCKS = Regex("""bytes/blocks x (\d+) blocks""")
    private val BYTES = Regex("""(\d+) total bytes""")

    private fun find(lines: List<String>, pattern: Regex) = lines.firstNotNullOfOrNull { pattern.find(it.withoutColours())?.groupValues?.get(1)?.trim() }
    private fun has(lines: List<String>, vararg texts: String) = lines.any { line -> texts.any { it in line.withoutColours() } }

    /** The output of `hf iclass reader`. */
    fun csn(lines: List<String>): String? = find(lines, CSN)

    /** The output of `hf 15 reader`. */
    fun iso15693Uid(lines: List<String>): String? = find(lines, UID_15)

    /** The output of `hf iclass chk`. */
    fun iclassKey(lines: List<String>): String? = find(lines, KEY)?.replace(" ", "")

    /** The output of `hf iclass loclass`. The client's other commands take this form of the key. */
    fun eliteKey(lines: List<String>): String? = find(lines, ELITE_KEY)?.takeIf { has(lines, "Key verified ( ok )") }

    /** The output of `lf t55xx chk`. */
    fun password(lines: List<String>): String? = find(lines, PASSWORD)

    /** The output of `lf t55xx detect`: block 0 of the chip. Null if none answered. */
    fun configuration(lines: List<String>): String? = find(lines, CONFIGURATION)

    /** The output of `hf 15 csetuid`. */
    fun uidSet(lines: List<String>): Boolean = has(lines, "Setting new UID ( ok )")

    /** The output of `hf 15 cfinalize`. */
    fun finalised(lines: List<String>): Boolean = has(lines, "Finalize ( ok )")

    /** The output of `hf 15 info`: how many blocks the card has. Not all cards say it. */
    fun blocks(lines: List<String>): Int? = find(lines, BLOCKS)?.toInt()

    /** The same, in bytes. */
    fun bytes(lines: List<String>): Int? = find(lines, BYTES)?.toInt()

    /** The output of `hf 15 rdbl`. */
    fun block(lines: List<String>): String? = find(lines, BLOCK)?.replace(" ", "")

    /** The card heard an `hf 15` command and does not want to do it. */
    fun refused(lines: List<String>): Boolean = has(lines, "card returned error")

    /** The output of `hf mfu dump`. The card keeps some pages to itself without a password. */
    fun partialDump(lines: List<String>): Boolean = has(lines, "Partial dump created")

    /** The output of the restore commands: some blocks did not make it, but the client went on. */
    fun missedBlocks(lines: List<String>): Boolean =
        has(lines, "failed to write block", "error writing blk", "command execution time out", "Too many retries")
}
