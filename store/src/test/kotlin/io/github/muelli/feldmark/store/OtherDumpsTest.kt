// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OtherDumpsTest {

    private fun t5577(configuration: String, last: String) =
        (configuration + "00000000".repeat(6) + last + "00000000" + "E0150A48" + "1234ABCD" + "00000000").hexToByteArray()

    @Test
    fun aT5577HasAPasswordOnlyIfItsConfigurationSaysSo() {
        assertThat(T55xxDump.password(t5577("00148050", "51243648"))).isEqualTo("51243648")
        assertThat(T55xxDump.password(t5577("00148040", "51243648"))).isNull()
        val other = t5577("00148050", "51243648").also { it[40] = 0 }
        assertThat(T55xxDump.samePage0(t5577("00148050", "51243648"), other)).isTrue()
        assertThat(T55xxDump.samePage0(t5577("00148050", "51243648"), t5577("00148050", "00000000"))).isFalse()
        assertThat(T55xxDump.samePage0(t5577("00148050", "51243648"), ByteArray(4))).isFalse()
    }

    @Test
    fun theSizeOfAVicinityCard() {
        fun bytes(text: String) = Iso15693Dump.bytes(text.encodeToByteArray())
        assertThat(bytes("""{"Card": {"bytesperpage": "04", "pagescount": "5000", "ic": "01"}}""")).isEqualTo(320)
        assertThat(bytes("""{"Card": {"bytesperpage": "08", "pagescount": "0001"}}""")).isEqualTo(2048)
        // Older clients write one byte.
        assertThat(bytes("""{"Card":{"bytesperpage":"04","pagescount":"1C"}}""")).isEqualTo(112)
        assertThat(bytes("{}")).isNull()
        assertThat(bytes("""{"bytesperpage": "04"}""")).isNull()
    }

    @Test
    fun anIclassIsWrittenUpToTheEndOfItsApplication() {
        val card = ByteArray(32 * 8).also { it[8] = 0x12 }
        assertThat(IclassDump.last(card)).isEqualTo(0x12)
        assertThat(IclassDump.last(card.copyOf(10 * 8))).isEqualTo(9)
        assertThat(IclassDump.isDump("hf-iclass-1A-dump.bin", 152)).isTrue()
        assertThat(IclassDump.isDump("hf-iclass-1A-dump.bin", 48)).isFalse()
        assertThat(IclassDump.isDump("hf-iclass-1A-dump.json", 152)).isFalse()
    }

    @Test
    fun anUltralightDumpSaysWhatItIs() {
        fun dump(version: String, pages: Int) = version.hexToByteArray().copyOf(56 + 4 * pages)
        val ntag215 = "0004040201001103"
        assertThat(UltralightDump.isComplete(dump(ntag215, 135))).isTrue()
        assertThat(UltralightDump.isComplete(dump(ntag215, 32))).isFalse()
        assertThat(UltralightDump.isComplete(dump("0000000000000000", 16))).isTrue()
        assertThat(UltralightDump.simulation(dump(ntag215, 135))).isEqualTo(7)
        assertThat(UltralightDump.simulation(dump("0000000000000000", 16))).isEqualTo(2)
        assertThat(UltralightDump.simulation(dump("0000000000000000", 48))).isEqualTo(13)
        assertThat(UltralightDump.simulation(dump("0004030104000F03", 60))).isEqualTo(14)
        assertThat(UltralightDump.isDump("a.bin", 596)).isTrue()
        assertThat(UltralightDump.isDump("a.json", 596)).isFalse()
        assertThat(UltralightDump.isDump("a.bin", 56)).isFalse()
    }
}
