// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.parser

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Reads the same golden files as [ClientOutputTest]. */
class MifareClassicTest {
    private fun golden(name: String): List<String> =
        checkNotNull(javaClass.getResource("/golden/$name.txt")) { name }.readText().lines()

    private val autopwn = golden("hf-mf-autopwn-mifare-classic-keys")
    private val hidden = listOf(
        FoundKey(1, KeyType.A, "5EC2E7000001"), FoundKey(1, KeyType.B, "5EC2E700000B"), FoundKey(2, KeyType.B, "5EC2E7000002"),
    )

    @Test
    fun allKeysOfTheCard() {
        val keys = autopwn.flatMap(MifareClassic::keys).toSet()
        assertThat(keys).hasSize(32)
        assertThat(keys).containsAtLeastElementsIn(hidden)
        assertThat(keys).contains(FoundKey(0, KeyType.B, "B0B1B2B3B4B5"))
    }

    @Test
    fun theTableAloneIsEnough() {
        // This is all there is if a dictionary has every key.
        val table = autopwn.dropWhile { "| key A" !in it }
        assertThat(table.flatMap(MifareClassic::keys)).hasSize(32)
    }

    @Test
    fun aKeyThatWasNotFoundIsNoKey() {
        assertThat(MifareClassic.keys("[+]  003 | 015 | ------------ | 0 | FFFFFFFFFFFF | D "))
            .containsExactly(FoundKey(3, KeyType.B, "FFFFFFFFFFFF"))
        assertThat(MifareClassic.keys("[+]  003 | 015 | ------------ | P | ------------ | P ")).isEmpty()
        assertThat(MifareClassic.keys("[=] Known key...... A0A1A2A3A4A5")).isEmpty()
    }

    @Test
    fun coloursDoNotMatter() {
        val line = "[\u001B[32m+\u001B[0m] Target sector \u001B[32m  1\u001B[0m key type \u001B[32mA\u001B[0m -- found valid key [ \u001B[32m5EC2E7000001\u001B[0m ]"
        assertThat(MifareClassic.keys(line)).containsExactly(hidden[0])
    }

    @Test
    fun theStepsInTheirOrder() {
        assertThat(autopwn.mapNotNull(MifareClassic::step).distinct())
            .containsExactly(AttackStep.DICTIONARY, AttackStep.NESTED, AttackStep.READ_B, AttackStep.DUMP).inOrder()
        assertThat(autopwn.mapNotNull(MifareClassic::target)).containsExactly(1 to KeyType.A, 1 to KeyType.B, 2 to KeyType.B).inOrder()
        assertThat(MifareClassic.step("[-] Nested attack failed --> try hardnested")).isEqualTo(AttackStep.HARDNESTED)
        assertThat(MifareClassic.step("[=] --- Enter static nested key recovery mode ---")).isEqualTo(AttackStep.STATIC_NESTED)
    }

    @Test
    fun howManyKeysWereTried() {
        assertThat(autopwn.mapNotNull(MifareClassic::loaded)).containsExactly(12, 64).inOrder()
        assertThat(MifareClassic.loaded("[+] Loaded  7 keys from dictionary file `/data/feldmark.dic`")).isEqualTo(7)
        assertThat(autopwn.mapNotNull(MifareClassic::tried)).containsExactly(TriedKeys(76, 29), TriedKeys(76, 29))
        // Dots for the time before share its line.
        assertThat(MifareClassic.tried("[=] ...[=] Chunk 61.5s | found 0/32 keys (85)")).isEqualTo(TriedKeys(85, 0))
        assertThat(MifareClassic.tried("[=] Running strategy 1")).isNull()
    }

    @Test
    fun aCardThatDoesNotAnswer() {
        assertThat(MifareClassic.missed("[#] chkKey: Failed at fast selecting the card!")).isTrue()
        assertThat(autopwn.filter(MifareClassic::missed)).isEmpty()
    }

    @Test
    fun keysFromAReader() {
        assertThat(golden("hf-mf-sim-reader").flatMap(MifareClassic::keys)).containsExactly(hidden[0], hidden[2]).inOrder()
    }

    @Test
    fun theCardOnTheAntenna() {
        assertThat(MifareClassic.uid(golden("hf-14a-reader-mifare-classic-keys"))).isEqualTo("9A 3B 5C 7D")
        assertThat(MifareClassic.uid(golden("hf-14a-reader-none"))).isNull()
    }

    @Test
    fun theSizeFromTheNameOfTheTag() {
        fun size(card: String) = ClassicSize.of(ClientOutput.hfSearch(golden("hf-search-$card")).tags.single().name)
        assertThat(size("mifare-classic-1k")).isEqualTo(ClassicSize.K1)
        assertThat(size("mifare-classic-4k")).isEqualTo(ClassicSize.K4)
        assertThat(ClassicSize.of("MIFARE Mini 0.3K")).isEqualTo(ClassicSize.MINI)
    }
}
