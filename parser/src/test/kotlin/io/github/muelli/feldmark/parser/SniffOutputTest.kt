// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.parser

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** The records are real sniffs from the client's repository. */
class SniffOutputTest {

    private fun golden(name: String): List<String> =
        checkNotNull(javaClass.getResource("/golden/$name.txt")).readText().lines().dropWhile { it.startsWith("#") }

    @Test
    fun aPasswordOfAnUltralight() {
        val frames = SniffOutput.frames(golden("hf-14a-list"))
        assertThat(frames.first()).isEqualTo(SniffedFrame(true, "26(7)", "REQA"))
        assertThat(frames[1]).isEqualTo(SniffedFrame(false, "44 00"))
        assertThat(frames).contains(SniffedFrame(true, "1B DA E5 57 96 [70 88]", "PWD-AUTH: DAE55796"))
        assertThat(SniffOutput.keys(golden("hf-14a-list"))).isEmpty()
    }

    @Test
    fun aMifareClassicIsDecrypted() {
        val output = golden("hf-mf-list")
        assertThat(SniffOutput.keys(output)).containsExactly("A0A1A2A3A4A5", "3B7E4FD575AD")
        val frames = SniffOutput.frames(output)
        assertThat(frames).contains(SniffedFrame(true, "44 70! 9A! 44", "READBLOCK(0)", plain = "30 00 02 A8"))
        assertThat(frames.single { it.plain.orEmpty().startsWith("56 DD 89 78 7A 88") }.fromReader).isFalse()
    }

    @Test
    fun aLongMessageHasSeveralLines() {
        val output = golden("hf-iclass-list")
        assertThat(SniffOutput.keys(output)).containsExactly("AEA684A6DAB23278")
        val frames = SniffOutput.frames(output)
        assertThat(frames).contains(SniffedFrame(false, "00 00 00 00 00 00 E0 14 " + "FF ".repeat(24) + "[FB DF]"))
        assertThat(frames).contains(SniffedFrame(false, "50 47 EF 4A", "CHECK SUCCESS"))
    }

    @Test
    fun anInventory() {
        assertThat(SniffOutput.frames(golden("hf-15-list"))).containsExactly(
            SniffedFrame(true, "26 01 00 [F6 0A]", "INVENTORY"),
            SniffedFrame(false, "00 01 83 60 79 3E 98 80 07 E0 [D4 33]"),
        ).inOrder()
        assertThat(SniffOutput.frames(listOf("[+] Recorded activity ( 0 bytes )"))).isEmpty()
    }

    @Test
    fun aClonerGivesAwayItsPassword() {
        val commands = SniffOutput.chipCommands(golden("lf-t55xx-sniff"))
        assertThat(commands).contains(ChipCommand("Default pwd write", "51243648", "00148050", 0, 0))
        assertThat(commands).contains(ChipCommand("Default Read", null, null, 6, 1))
        assertThat(commands).contains(ChipCommand("Default write/pwd read", null, "FF83C033", 1, 0))
        assertThat(SniffOutput.password(commands)).isEqualTo("51243648")
        // Noise looks like one command with a password.
        assertThat(SniffOutput.password(commands.take(1))).isNull()
        assertThat(SniffOutput.chipCommands(golden("lf-t55xx-sniff-none"))).isEmpty()
    }
}
