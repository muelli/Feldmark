// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

import io.github.muelli.feldmark.parser.ClassicSize
import io.github.muelli.feldmark.parser.FoundKey
import io.github.muelli.feldmark.parser.KeyType

/** The known keys of a sector, 12 hex digits each. */
data class SectorKeys(val sector: Int, val a: String?, val b: String?)

/** Reads and writes MIFARE Classic contents. The dump formats of the client are plain bytes (`.bin`, `.mfd`), one block per line (`.eml`), and `.json`. */
object MifareClassicDump {
    private const val BLOCK = 16
    private const val KEY = 6
    private const val KEY_B = 10
    private val DEFAULT_ACCESS = "FF078069".hexToByteArray()

    // Mini, 1K, 1K EV1 with its two hidden sectors, 2K, 4K
    private val SIZES = setOf(320, 1024, 1152, 2048, 4096)
    private val JSON_BLOCK = Regex("\"(\\d{1,3})\"\\s*:\\s*\"([0-9A-Fa-f]{32})\"")
    private val EML_LINE = Regex("[0-9A-Fa-f]{32}")

    /** Null if it is not a complete MIFARE Classic dump. */
    fun bytes(content: ByteArray): ByteArray? {
        if (content.size in SIZES) return content
        if (content.size > 100_000) return null
        val text = content.decodeToString()
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val blocks = if (lines.all(EML_LINE::matches)) lines else {
            if ("\"mfc" !in text) return null
            val byNumber = JSON_BLOCK.findAll(text).associate { it.groupValues[1].toInt() to it.groupValues[2] }
            byNumber.keys.indices.map { byNumber[it] ?: return null }
        }
        return blocks.joinToString("").hexToByteArray().takeIf { it.size in SIZES }
    }

    /** The keys stand in the last block of each sector. Empty if [content] is something else. */
    fun keys(content: ByteArray): List<SectorKeys> {
        val dump = bytes(content) ?: return emptyList()
        return trailers(dump.size).mapIndexed { sector, start -> SectorKeys(sector, hex(dump, start), hex(dump, start + KEY_B)) }
    }

    /** As single keys. All zeros stand for a key that the card did not give away, so they are left out. */
    fun foundKeys(content: ByteArray): List<FoundKey> = keys(content)
        .flatMap { (sector, a, b) -> listOfNotNull(a?.let { FoundKey(sector, KeyType.A, it) }, b?.let { FoundKey(sector, KeyType.B, it) }) }
        .filter { it.key != "000000000000" }

    /** Where the last block of each sector starts. From sector 32 on, a sector has 16 blocks instead of 4. */
    private fun trailers(size: Int): List<Int> = generateSequence(0) { it + 1 }
        .map { sector -> (if (sector < 32) sector * 4 + 3 else 128 + (sector - 32) * 16 + 15) * BLOCK }
        .takeWhile { it < size }.toList()

    private fun hex(dump: ByteArray, start: Int) = dump.toHexString(start, start + KEY, HexFormat.UpperCase)

    /** The client's key file: all keys A, then all keys B. It has no way to say that a key is unknown. */
    fun keyFile(keys: List<SectorKeys>, size: ClassicSize): ByteArray {
        val bySector = keys.associateBy { it.sector }
        val a = (0 until size.sectors).map { bySector[it]?.a }
        val b = (0 until size.sectors).map { bySector[it]?.b }
        return (a + b).joinToString("") { it ?: UNKNOWN }.hexToByteArray()
    }

    /** The reverse of [keyFile]. A key FFFFFFFFFFFF may stand for an unknown one, so it is left out. */
    fun fromKeyFile(content: ByteArray): List<FoundKey> {
        val sectors = content.size / (2 * KEY)
        if (sectors == 0 || content.size != sectors * 2 * KEY) return emptyList()
        return (0 until 2 * sectors).map { FoundKey(it % sectors, KeyType.entries[it / sectors], hex(content, it * KEY)) }
            .filter { it.key != UNKNOWN }
    }

    /**
     * What the Proxmark shall imitate for a reader: the contents of [dump] if there is one, with the known keys.
     * An unknown key is all zeros, so a login with it fails, and the Proxmark can work out the real one.
     */
    fun image(dump: ByteArray?, keys: List<SectorKeys>, size: ClassicSize): ByteArray {
        val image = dump?.let(::bytes)?.copyOf(size.bytes) ?: ByteArray(size.bytes)
        val bySector = keys.associateBy { it.sector }
        trailers(size.bytes).forEachIndexed { sector, start ->
            val access = image.copyOfRange(start + KEY, start + KEY_B)
            (bySector[sector]?.a?.hexToByteArray() ?: ByteArray(KEY)).copyInto(image, start)
            (if (access.all { it == 0.toByte() }) DEFAULT_ACCESS else access).copyInto(image, start + KEY)
            (bySector[sector]?.b?.hexToByteArray() ?: ByteArray(KEY)).copyInto(image, start + KEY_B)
        }
        return image
    }

    private const val UNKNOWN = "FFFFFFFFFFFF"
}
