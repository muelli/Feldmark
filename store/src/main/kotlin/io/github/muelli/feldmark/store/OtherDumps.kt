// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

/** The client's `.bin` of a T5577: page 0 with 8 blocks and page 1 with 4, 4 bytes each. */
object T55xxDump {
    const val SIZE = 48
    private const val PASSWORD_BIT = 0x10

    /** What a chip with these contents wants to hear before it talks. Null if it wants nothing. */
    fun password(content: ByteArray): String? =
        if (content[3].toInt() and PASSWORD_BIT == 0) null else content.toHexString(28, 32, HexFormat.UpperCase)

    /** Page 1 also has the maker's data, which some chips refuse to take. */
    fun samePage0(a: ByteArray, b: ByteArray) = a.size == SIZE && b.size == SIZE && a.copyOf(32).contentEquals(b.copyOf(32))
}

/** The client's `.bin` of an iCLASS: 8 bytes per block, from block 0 on. */
object IclassDump {
    private const val BLOCK = 8

    /** Before it are the card's own number, its configuration and its keys. */
    const val FIRST = 6

    fun isDump(name: String, size: Long) = name.endsWith(".bin") && size % BLOCK == 0L && size / BLOCK in FIRST + 1L..256L

    /** The last block of the application that the key opens, or of the file. The configuration in block 1 says it. */
    fun last(content: ByteArray): Int = minOf(content[BLOCK].toInt() and 0xFF, content.size / BLOCK - 1)
}

/** The client's `.json` of an ISO 15693 card. */
object Iso15693Dump {
    private fun number(content: String, name: String): Int? =
        // One or two bytes, the lower one first.
        Regex(""""$name": *"([0-9A-Fa-f]{2})([0-9A-Fa-f]{2})?"""").find(content)?.let { (it.groupValues[2] + it.groupValues[1]).toInt(16) }

    /** How much the card holds. Null if the file does not say. */
    fun bytes(content: ByteArray): Int? {
        val text = content.decodeToString()
        return (number(text, "pagescount") ?: return null) * (number(text, "bytesperpage") ?: return null)
    }
}

/** The client's `.bin` of a MIFARE Ultralight or NTAG: a header with the version, then 4 bytes per page. */
object UltralightDump {
    private const val HEADER = 56
    private const val PAGE = 4

    /** By the product and the size in the version that the card reports. */
    private val PAGES = mapOf(
        (0x03 to 0x0B) to 20, (0x03 to 0x0E) to 41, // Ultralight EV1
        (0x04 to 0x0F) to 45, (0x04 to 0x11) to 135, (0x04 to 0x13) to 231, // NTAG 213, 215 and 216
    )

    fun isDump(name: String, size: Long) = name.endsWith(".bin") && size % PAGE == 0L && size in HEADER + 16L * PAGE..HEADER + 256L * PAGE

    private fun pages(content: ByteArray) = (content.size - HEADER) / PAGE
    private fun version(content: ByteArray) = content.copyOf(8)

    /** False if the card kept some pages to itself. True if we cannot know. */
    fun isComplete(content: ByteArray): Boolean = version(content).let { v ->
        pages(content) >= (PAGES[v[2].toInt() to v[6].toInt()] ?: 0)
    }

    /** The number that `hf mfu sim` wants for this kind of card. */
    fun simulation(content: ByteArray): Int {
        val version = version(content)
        return when {
            version.all { it == 0.toByte() } -> if (pages(content) >= 44) ULTRALIGHT_C else ULTRALIGHT
            version[2].toInt() == 0x03 && version[4].toInt() == 0x04 -> ULTRALIGHT_AES
            else -> EV1_OR_NTAG
        }
    }

    private const val ULTRALIGHT = 2
    private const val EV1_OR_NTAG = 7
    private const val ULTRALIGHT_C = 13
    private const val ULTRALIGHT_AES = 14
}
