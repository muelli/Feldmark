// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

import io.github.muelli.feldmark.parser.ClassicSize

/** What is wrong with an image. The number of a block is its place on the card. */
sealed interface ImageProblem {
    /** Readers cannot select a card with a wrong check byte, and some magic cards are lost with it. */
    data class CheckByte(val expected: Int) : ImageProblem

    /** Such access bits lock the sector for good. */
    data class AccessBits(val block: Int) : ImageProblem
}

/**
 * The contents of a MIFARE Classic, for the editor. It does not change: [with] makes a new one.
 * [uidLength] is that of the card, as the contents do not tell. With 7 bytes, there is no check byte in block 0.
 */
class ClassicImage(private val bytes: ByteArray, private val uidLength: Int) {
    val size: ClassicSize = requireNotNull(ClassicSize.of(bytes.size))
    val blocks: Int get() = size.bytes / BLOCK
    val uid: String get() = bytes.copyOf(uidLength).joinToString(" ") { "%02X".format(it) }

    /** Without the maker's sectors of a 1K EV1. */
    fun content(): ByteArray = bytes.copyOf(size.bytes)

    /** 32 hex digits. */
    fun block(number: Int): String = bytes.toHexString(number * BLOCK, number * BLOCK + BLOCK, HexFormat.UpperCase)

    /** A new UID gets its check byte. If only the check byte differs, it stays as the user wants it. */
    fun with(number: Int, hex: String): ClassicImage {
        val block = hex.hexToByteArray()
        require(block.size == BLOCK)
        if (number == 0 && uidLength == CHECKED_UID && !block.copyOf(CHECKED_UID).contentEquals(bytes.copyOf(CHECKED_UID))) {
            block[CHECKED_UID] = checkByte(block)
        }
        return ClassicImage(bytes.copyOf().also { block.copyInto(it, number * BLOCK) }, uidLength)
    }

    /** Takes a block of [original] as it is, even with a wrong check byte. */
    fun restore(number: Int, original: ClassicImage): ClassicImage =
        ClassicImage(bytes.copyOf().also { original.bytes.copyInto(it, number * BLOCK, number * BLOCK, (number + 1) * BLOCK) }, uidLength)

    fun changes(original: ClassicImage): List<Int> = (0 until blocks).filter { block(it) != original.block(it) }

    /** The rights in the last block of a sector, or null if they are invalid. */
    fun access(trailer: Int): AccessBits? = AccessBits.of(bytes, trailer * BLOCK + ACCESS)

    fun problems(): List<ImageProblem> = listOfNotNull(
        checkByte(bytes).takeIf { uidLength == CHECKED_UID && it != bytes[CHECKED_UID] }?.let { ImageProblem.CheckByte(it.toInt() and 0xFF) },
    ) + (0 until blocks).filter { isTrailer(it) && !isUnread(it) && access(it) == null }.map { ImageProblem.AccessBits(it) }

    /** A sector that was not read has zeros for its access bits. */
    private fun isUnread(trailer: Int) = (0 until ACCESS_SIZE).all { bytes[trailer * BLOCK + ACCESS + it] == 0.toByte() }

    /** For a card or the emulation: sectors that were not read get the access bits of a new card. */
    fun complete(): ByteArray = content().also { content ->
        (0 until blocks).filter { isTrailer(it) && isUnread(it) }.forEach { DEFAULT_ACCESS.copyInto(content, it * BLOCK + ACCESS) }
    }

    companion object {
        private const val BLOCK = 16
        private const val ACCESS = 6
        private const val ACCESS_SIZE = 4
        private const val CHECKED_UID = 4
        private val DEFAULT_ACCESS = "FF078069".hexToByteArray()

        private fun checkByte(uid: ByteArray): Byte = (0 until CHECKED_UID).fold(0) { check, i -> check xor uid[i].toInt() }.toByte()

        /** From sector 32 on, a sector has 16 blocks instead of 4. */
        fun sector(block: Int): Int = if (block < 128) block / 4 else 32 + (block - 128) / 16
        fun firstBlock(sector: Int): Int = if (sector < 32) sector * 4 else 128 + (sector - 32) * 16
        fun isTrailer(block: Int): Boolean = firstBlock(sector(block) + 1) == block + 1

        /** Null if [content] is not a complete dump. */
        fun of(content: ByteArray, uidLength: Int): ClassicImage? = MifareClassicDump.bytes(content)?.let { ClassicImage(it, uidLength) }
    }
}

/** The four conditions of a sector, 0 to 7: for its three data blocks (or groups of five), and for the block with the keys. */
data class AccessBits(val data: List<Int>, val trailer: Int) {
    companion object {
        /** Each bit is there twice, once inverted. Null if they do not match. */
        internal fun of(bytes: ByteArray, start: Int): AccessBits? {
            fun nibble(index: Int) = bytes[start + index / 2].toInt() shr (if (index % 2 == 0) 0 else 4) and 0xF
            val inverted = listOf(nibble(0), nibble(1), nibble(2))
            val bits = listOf(nibble(3), nibble(4), nibble(5))
            if (bits.zip(inverted).any { (bit, other) -> bit xor 0xF != other }) return null
            val conditions = (0..3).map { block -> bits.fold(0) { value, nibble -> value shl 1 or (nibble shr block and 1) } }
            return AccessBits(conditions.take(3), conditions[3])
        }
    }
}
