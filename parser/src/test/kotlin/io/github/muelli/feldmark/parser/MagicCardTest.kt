// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.parser

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MagicCardTest {
    private fun golden(name: String): List<String> =
        checkNotNull(javaClass.getResource("/golden/$name.txt")) { name }.readText().lines()

    private fun method(card: String) = WriteMethod.of(ClientOutput.hfSearch(golden("hf-search-$card")).tags.single().magic)

    @Test
    fun theMethodFollowsFromTheSearch() {
        assertThat(method("mifare-classic-gen1a")).isEqualTo(WriteMethod.GEN_1A)
        assertThat(method("mifare-classic-gen4")).isEqualTo(WriteMethod.GTU)
        assertThat(method("mifare-classic-1k")).isNull()
    }

    /** The names are from detect_mf_magic in client/src/mifare/mifarehost.c. */
    @Test
    fun theOtherNamesOfTheClient() {
        fun of(vararg magic: String) = WriteMethod.of(magic.toList())
        assertThat(of("Gen 2 / CUID")).isEqualTo(WriteMethod.GEN_2)
        assertThat(of("Gen 3 / APDU ( possibly )")).isEqualTo(WriteMethod.GEN_3)
        assertThat(of("Write Once / FUID")).isEqualTo(WriteMethod.WRITE_ONCE)
        assertThat(of("Gen 4 GDM / USCUID ( Gen4 Magic Wakeup )")).isEqualTo(WriteMethod.GDM)
        assertThat(of("Gen 4 GDM / USCUID ( Gen1 Magic Wakeup )")).isEqualTo(WriteMethod.GEN_1A)
        // The better way wins.
        assertThat(of("Gen 2 / CUID", "Gen 4 GTU")).isEqualTo(WriteMethod.GTU)
        for (other in listOf("Gen 1b", "Super card ( Gen 2 )", "Gen 4 GDM / USCUID ( Magic Auth )", "Gen 4 GDM / USCUID ( ZUID Gen1 Magic Wakeup )")) {
            assertThat(of(other)).isNull()
        }
    }

    @Test
    fun onlyWrittenBlocksCount() {
        val written = golden("hf-mf-restore").mapNotNull(CardWriter::written)
        // The card has other keys in sectors 0 and 1. In sector 2, only key A fits.
        assertThat(written).containsExactlyElementsIn(8..63).inOrder()
        assertThat(CardWriter.written("[=]    3 | ${"00 ".repeat(16)}| ( fail ) key B")).isNull()
    }

    @Test
    fun aLoadedCard() {
        assertThat(CardWriter.loaded(golden("hf-mf-cload"))).isEqualTo(64)
        assertThat(CardWriter.loaded(listOf("[!] Can't set magic card block: 0"))).isEqualTo(0)
    }
}
