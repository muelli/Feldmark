// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.parser.ClassicSize
import io.github.muelli.feldmark.parser.FoundKey
import io.github.muelli.feldmark.parser.KeyType
import org.junit.Test

class MifareClassicDumpTest {
    /** Each sector's keys hold its number. */
    private fun dump(size: Int): ByteArray = ByteArray(size).also { dump ->
        val sectors = if (size <= 2048) size / 64 else 40
        for (sector in 0 until sectors) {
            val end = if (sector < 32) (sector + 1) * 64 else 2048 + (sector - 31) * 256
            dump.fill(sector.toByte(), end - 16, end - 10)
            dump.fill((0xF0 - sector).toByte(), end - 6, end)
        }
    }

    private fun blocks(size: Int) = dump(size).toList().chunked(16).map { it.toByteArray().toHexString() }

    @Test
    fun keysOfEverySize() {
        for ((size, sectors) in listOf(320 to 5, 1024 to 16, 1152 to 18, 2048 to 32, 4096 to 40)) {
            val keys = MifareClassicDump.keys(dump(size))
            assertThat(keys).hasSize(sectors)
            assertThat(keys.last().sector).isEqualTo(sectors - 1)
            assertThat(keys.last().a).isEqualTo("%02X".format(sectors - 1).repeat(6))
            assertThat(keys.last().b).isEqualTo("%02X".format(0xF0 - sectors + 1).repeat(6))
        }
    }

    @Test
    fun theTextFormatsHoldTheSame() {
        val eml = blocks(1024).joinToString("\r\n")
        // As in the client's saveFileJSON, but shorter.
        val json = blocks(1024).withIndex().joinToString(",\n", "{\n\"Created\": \"proxmark3\",\n\"FileType\": \"mfc v2\",\n\"blocks\": {\n", "\n}\n}") {
            "\"${it.index}\": \"${it.value.uppercase()}\""
        }
        for (text in listOf(eml, json)) assertThat(MifareClassicDump.bytes(text.encodeToByteArray())).isEqualTo(dump(1024))
    }

    @Test
    fun theKeyFileOfTheClient() {
        val file = MifareClassicDump.keyFile(listOf(SectorKeys(0, "A0A1A2A3A4A5", null), SectorKeys(4, null, "B0B1B2B3B4B5")), ClassicSize.MINI)
        assertThat(file.toHexString()).isEqualTo("a0a1a2a3a4a5" + "f".repeat(12 * 8) + "b0b1b2b3b4b5")
        assertThat(MifareClassicDump.fromKeyFile(file))
            .containsExactly(FoundKey(0, KeyType.A, "A0A1A2A3A4A5"), FoundKey(4, KeyType.B, "B0B1B2B3B4B5"))
        assertThat(MifareClassicDump.fromKeyFile(ByteArray(13))).isEmpty()
    }

    @Test
    fun theImageForAReader() {
        val empty = MifareClassicDump.image(null, emptyList(), ClassicSize.K1)
        assertThat(empty.size).isEqualTo(1024)
        assertThat(empty.copyOfRange(48, 64).toHexString()).isEqualTo("000000000000ff078069000000000000")

        // The dump's own trailers may hold placeholders, so only known keys count. The access bits stay.
        val dump = dump(4096).also { byteArrayOf(0x7F, 7, 0x88.toByte(), 0x69).copyInto(it, 4096 - 10) }
        val image = MifareClassicDump.image(dump, listOf(SectorKeys(39, "A0A1A2A3A4A5", null)), ClassicSize.K4)
        assertThat(image.copyOfRange(4080, 4096).toHexString()).isEqualTo("a0a1a2a3a4a57f078869000000000000")
        assertThat(image.copyOfRange(64 + 48, 64 + 54)).isEqualTo(ByteArray(6))
    }

    @Test
    fun otherFilesHaveNoKeys() {
        val gap = "\"mfc v2\" \"0\": \"${"0".repeat(32)}\", \"2\": \"${"0".repeat(32)}\""
        for (content in listOf(byteArrayOf(), ByteArray(1000), gap.encodeToByteArray(), "{}".encodeToByteArray())) {
            assertThat(MifareClassicDump.keys(content)).isEmpty()
        }
    }
}
