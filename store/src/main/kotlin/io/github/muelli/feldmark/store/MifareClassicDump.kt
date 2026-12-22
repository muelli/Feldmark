// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

/** Both keys of a sector as the dump has them, 12 hex digits each. */
data class SectorKeys(val sector: Int, val a: String, val b: String)

/** Reads the dump formats of the client: plain bytes (`.bin`, `.mfd`), one block per line (`.eml`), and `.json`. */
object MifareClassicDump {
    private const val BLOCK = 16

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
        // From sector 32 on, a sector has 16 blocks instead of 4.
        return generateSequence(0) { it + 1 }
            .map { sector -> if (sector < 32) sector * 4 + 3 else 128 + (sector - 32) * 16 + 15 }
            .takeWhile { it * BLOCK < dump.size }
            .mapIndexed { sector, block ->
                val start = block * BLOCK
                SectorKeys(sector, hex(dump, start), hex(dump, start + 10))
            }.toList()
    }

    private fun hex(dump: ByteArray, start: Int) = dump.toHexString(start, start + 6, HexFormat.UpperCase)
}
