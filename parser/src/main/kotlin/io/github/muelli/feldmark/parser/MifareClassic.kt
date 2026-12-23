// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.parser

enum class KeyType { A, B }

data class FoundKey(val sector: Int, val type: KeyType, val key: String)

/** [option] selects the size in the client's commands. */
enum class ClassicSize(val option: String, val sectors: Int, val bytes: Int) {
    MINI("--mini", 5, 320), K1("--1k", 16, 1024), K2("--2k", 32, 2048), K4("--4k", 40, 4096);

    companion object {
        /** [type] is the client's name for the tag. */
        fun of(type: String): ClassicSize = when {
            "Mini" in type -> MINI
            "4K" in type.uppercase() -> K4
            "2K" in type.uppercase() -> K2
            else -> K1
        }

        /** Null if [bytes] is no size of a dump. A 1K EV1 has two more sectors, which belong to its maker. */
        fun of(bytes: Int): ClassicSize? = if (bytes == 1152) K1 else entries.firstOrNull { it.bytes == bytes }
    }
}

/** What the client does during `hf mf autopwn -v`. */
enum class AttackStep { DICTIONARY, DARKSIDE, NESTED, HARDNESTED, STATIC_NESTED, STATIC_ENCRYPTED, READ_B, DUMP }

/** One batch of [keys] was tried on all sectors. [found] is what the client knows since its start. */
data class TriedKeys(val keys: Int, val found: Int)

/** Reads the output of `hf mf autopwn -v` and `hf mf sim -x`, line by line while the command runs. */
object MifareClassic {
    private val FOUND = Regex("""Target sector +(\d+) key type ([AB]) -- found valid key \[ ([0-9A-Fa-f]{12}) ]""")
    private val ROW = Regex("""^\[\+] +(\d{3}) \| \d{3} \| ([0-9A-F]{12}|-{12}) \| (\w) \| ([0-9A-F]{12}|-{12}) \| (\w)""")
    private val READER = Regex("""Reader is trying authenticate with: Key ([AB]), sector (\d+): \[([0-9a-f]{12})]""")
    private val STEPS = listOf(
        "Enter dictionary recovery" to AttackStep.DICTIONARY,
        "Enter darkside key recovery" to AttackStep.DARKSIDE,
        "Enter nested key recovery" to AttackStep.NESTED,
        "Enter hardnested key recovery" to AttackStep.HARDNESTED,
        "moving to hardnested" to AttackStep.HARDNESTED,
        "try hardnested" to AttackStep.HARDNESTED,
        "Enter static nested key recovery" to AttackStep.STATIC_NESTED,
        "Static Encrypted Nonce Key Recovery" to AttackStep.STATIC_ENCRYPTED,
        "Enter read B key recovery" to AttackStep.READ_B,
        "Dumping card content" to AttackStep.DUMP,
    )
    private val TARGET = Regex("""^\[=] Sector +(\d+),? key type ([AB])""")
    private val LOADED = Regex("""oaded +(\d+) (?:user keys|hardcoded keys|keys from dictionary)""")
    private val TRIED = Regex("""Chunk [\d.]+s \| found (\d+)/\d+ keys \((\d+)\)""")
    private val UID = Regex("""^\[\+] +UID: ([0-9A-F]{2}(?: [0-9A-F]{2})*)""")

    /** If a dictionary has all keys, the client names them only in the table at the end. */
    fun keys(output: String): List<FoundKey> {
        val line = output.withoutColours()
        FOUND.find(line)?.destructured?.let { (sector, type, key) -> return listOf(found(sector, type, key)) }
        READER.find(line)?.destructured?.let { (type, sector, key) -> return listOf(found(sector, type, key)) }
        val (sector, a, foundA, b, foundB) = ROW.find(line)?.destructured ?: return emptyList()
        // "0" stands for a key that was not found.
        return listOfNotNull(
            found(sector, "A", a).takeIf { foundA != "0" && '-' !in a },
            found(sector, "B", b).takeIf { foundB != "0" && '-' !in b },
        )
    }

    private fun found(sector: String, type: String, key: String) = FoundKey(sector.toInt(), KeyType.valueOf(type), key.uppercase())

    fun step(line: String): AttackStep? = line.withoutColours().let { STEPS.firstOrNull { (text, _) -> text in it }?.second }

    /** The sector and the key that the current step looks for. */
    fun target(line: String): Pair<Int, KeyType>? =
        TARGET.find(line.withoutColours())?.destructured?.let { (sector, type) -> sector.toInt() to KeyType.valueOf(type) }

    /** The client tries all keys that such lines name, in [ROUNDS]. */
    fun loaded(line: String): Int? = LOADED.find(line.withoutColours())?.groupValues?.get(1)?.toInt()

    fun tried(line: String): TriedKeys? =
        TRIED.find(line.withoutColours())?.destructured?.let { (found, keys) -> TriedKeys(keys.toInt(), found.toInt()) }

    /** The Proxmark says so for each key that it could not try, after five attempts to reach the card. */
    fun missed(line: String) = "Failed at fast selecting the card" in line

    /** The dump lacks blocks. */
    fun partial(output: List<String>) = output.any { "PARTIAL complete" in it.withoutColours() }

    /** The client's "strategies": the first is quick and finds common keys, the second tries every key on every sector. */
    const val ROUNDS = 2

    /** From the output of `hf 14a reader`. Null without a card. */
    fun uid(output: List<String>): String? = output.firstNotNullOfOrNull { UID.find(it.withoutColours()) }?.groupValues?.get(1)
}
