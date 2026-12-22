// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.parser

/** How the client writes a complete MIFARE Classic, with block 0 and the UID in it. */
enum class WriteMethod {
    /** `hf mf cload`: a special wake-up opens the card without keys. */
    GEN_1A,

    /** `hf mf cload --gdm`: the same with another wake-up. */
    GDM,

    /** `hf mf gload`, with the factory password. */
    GTU,

    /** `hf mf gen3blk` for block 0, and `hf mf restore` for the rest. */
    GEN_3,

    /** `hf mf restore`: block 0 is like the others, so the keys of the card are needed. */
    GEN_2,

    /** As [GEN_2], but block 0 can be written only once. */
    WRITE_ONCE,

    /** `hf mf restore` on a card that is not magic. Block 0 stays as it is. */
    ORDINARY,
    ;

    companion object {
        // The names as the client prints them, the best way first. Not here, because the client has no simple way
        // to write a complete card: Gen 1b, super cards, and USCUID with magic authentication or as ZUID.
        private val NAMES = listOf(
            "Gen 4 GTU" to GTU,
            "Gen 1a" to GEN_1A,
            "Gen 4 GDM / USCUID ( Gen1 Magic Wakeup )" to GEN_1A,
            "Gen 4 GDM / USCUID ( Gen4 Magic Wakeup )" to GDM,
            "Gen 3 / APDU" to GEN_3,
            "Gen 2 / CUID" to GEN_2,
            "Write Once / FUID" to WRITE_ONCE,
        )

        /** [magic] is what the client says about the card. Null if there is no known way. */
        fun of(magic: List<String>): WriteMethod? =
            NAMES.firstOrNull { (name, _) -> magic.any { it.startsWith(name) } }?.second
    }
}

/** Reads the output of the commands that write a MIFARE Classic. */
object CardWriter {
    private val ROW = Regex("""^\[=] +(\d+) \| (?:[0-9A-F]{2} ){16}\| \( ok \)""")
    private val LOADED = Regex("""^\[\+] Card loaded (\d+) blocks from file""")

    /** The number of a block that `hf mf restore` has written. */
    fun written(line: String): Int? = ROW.find(line.withoutColours())?.groupValues?.get(1)?.toInt()

    /** How many blocks `hf mf cload` or `hf mf gload` has written. They write all or fail. */
    fun loaded(output: List<String>): Int =
        output.firstNotNullOfOrNull { LOADED.find(it.withoutColours()) }?.groupValues?.get(1)?.toInt() ?: 0
}
