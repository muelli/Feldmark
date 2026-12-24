// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.parser

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BadgeTest {

    private fun golden(name: String): List<String> =
        checkNotNull(javaClass.getResource("/golden/$name.txt")).readText().lines().dropWhile { it.startsWith("#") }

    private fun badge(name: String) = ClientOutput.lfSearch(golden("lf-search-$name")).tags.single().let { Badge.of(it.name, it.id, it.details) }

    @Test
    fun whatTheSearchFoundCanBeSentAgain() {
        fun raw(kind: String, data: String) = Badge("lf $kind clone -r $data", "lf $kind sim -r $data")
        assertThat(badge("hid-prox")).isEqualTo(raw("hid", "000000000000002006e22b11"))
        assertThat(badge("hid-prox-48")).isEqualTo(raw("hid", "09e000000001400076000c86"))
        assertThat(badge("indala")).isEqualTo(raw("indala", "a0000000af49d2a2"))
        assertThat(badge("io-prox")).isEqualTo(raw("io", "00784ee03aedadc3"))
        assertThat(badge("keri")).isEqualTo(raw("keri", "E00000008001B669"))
        assertThat(badge("paradox")).isEqualTo(raw("paradox", "0f55555695596a6a9999a59a"))
        assertThat(badge("gallagher")).isEqualTo(raw("gallagher", "7FEAA30D4ED09A35968D6190"))
        assertThat(badge("awid")).isEqualTo(Badge("lf awid clone --fmt 26 --fc 15 --cn 259", "lf awid sim --fmt 26 --fc 15 --cn 259"))
        assertThat(badge("viking")).isEqualTo(Badge("lf viking clone --cn 0001A337", "lf viking sim --cn 0001A337"))
        assertThat(badge("em410x")!!.clone).matches("lf em 410x clone --id [0-9A-F]{10}")
    }

    @Test
    fun whatWeDoNotKnowEnoughAboutIsLeftAlone() {
        assertThat(badge("fdx-b")).isNull()
        assertThat(badge("t5577-blank")).isNull()
        assertThat(Badge.of("AWID", null, listOf(Detail(Field.FACILITY_CODE, "1"), Detail(Field.CARD_NUMBER, "2")))).isNull()
        assertThat(Badge.of("HID Prox", null, listOf(Detail(Field.RAW, "20; quit")))).isNull()
        assertThat(Badge.of("EM410x", "01 02", emptyList())).isNull()
    }

    @Test
    fun keysAndNumbersInTheOutput() {
        assertThat(CardOutput.csn(golden("hf-iclass-reader"))).isEqualTo("1A 2B 3C 01 F8 FF 12 E0")
        assertThat(CardOutput.iso15693Uid(golden("hf-15-reader"))).isEqualTo("E0 04 01 50 12 34 56 78")
        assertThat(CardOutput.iclassKey(golden("hf-iclass-chk"))).isEqualTo("AEA684A6DAB23278")
        assertThat(CardOutput.iclassKey(golden("hf-iclass-chk-none"))).isNull()
        assertThat(CardOutput.eliteKey(golden("hf-iclass-loclass"))).isEqualTo("5B7C62C491C11B39")
        // The client prints a key that failed its own test too.
        assertThat(CardOutput.eliteKey(golden("hf-iclass-loclass").filter { "verified" !in it })).isNull()
        assertThat(CardOutput.password(golden("lf-t55xx-chk"))).isEqualTo("51243648")
        assertThat(CardOutput.password(golden("lf-t55xx-detect-locked"))).isNull()
        assertThat(CardOutput.configuration(golden("lf-t55xx-detect"))).isEqualTo("000880E0")
        assertThat(CardOutput.configuration(golden("lf-t55xx-detect-locked"))).isNull()
    }

    @Test
    fun blocksOfAVicinityCard() {
        assertThat(CardOutput.blocks(golden("hf-15-info-iso15693-slix2"))).isEqualTo(80)
        assertThat(CardOutput.bytes(golden("hf-15-info-iso15693-slix2"))).isEqualTo(320)
        assertThat(CardOutput.blocks(golden("hf-15-info-iso15693-plain"))).isNull()
        assertThat(CardOutput.bytes(golden("hf-15-info-iso15693-plain"))).isNull()
        assertThat(CardOutput.block(golden("hf-15-rdbl"))).isEqualTo("A52B442C")
        assertThat(CardOutput.refused(golden("hf-15-rdbl"))).isFalse()
        assertThat(CardOutput.block(listOf("[=] A5 2B 44 2C | - | .+D,"))).isEqualTo("A52B442C")
        // The client prints this apart from its other output, so it is not in a golden file.
        val refusal = listOf("[!!] iso15693 card returned error 16: The specified block is not available (doesn't exist).")
        assertThat(CardOutput.block(refusal)).isNull()
        assertThat(CardOutput.refused(refusal)).isTrue()
    }

    @Test
    fun howAWriteEnded() {
        assertThat(CardOutput.uidSet(golden("hf-15-csetuid"))).isTrue()
        assertThat(CardOutput.uidSet(golden("hf-15-csetuid-none"))).isFalse()
        assertThat(CardOutput.finalised(golden("hf-15-cfinalize"))).isTrue()
        assertThat(CardOutput.finalised(golden("hf-15-cfinalize-none"))).isFalse()
        assertThat(CardOutput.partialDump(golden("hf-mfu-dump-locked"))).isTrue()
        assertThat(CardOutput.partialDump(golden("hf-mfu-dump"))).isFalse()
        assertThat(CardOutput.missedBlocks(golden("hf-mfu-dump"))).isFalse()
        assertThat(CardOutput.missedBlocks(listOf("[!] failed to write block 5"))).isTrue()
    }
}
