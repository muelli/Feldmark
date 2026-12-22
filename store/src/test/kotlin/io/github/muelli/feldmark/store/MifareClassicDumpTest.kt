// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

import com.google.common.truth.Truth.assertThat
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
    fun otherFilesHaveNoKeys() {
        val gap = "\"mfc v2\" \"0\": \"${"0".repeat(32)}\", \"2\": \"${"0".repeat(32)}\""
        for (content in listOf(byteArrayOf(), ByteArray(1000), gap.encodeToByteArray(), "{}".encodeToByteArray())) {
            assertThat(MifareClassicDump.keys(content)).isEmpty()
        }
    }
}
