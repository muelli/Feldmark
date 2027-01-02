// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.parser

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.github.muelli.feldmark.parser.Field.*
import java.io.File
import org.junit.Test

/** The golden files are output of the pinned client. `scripts/make-golden.py` writes them. */
class ClientOutputTest {
    private fun golden(name: String): List<String> =
        checkNotNull(javaClass.getResource("/golden/$name.txt")) { name }.readText().removeSuffix("\n").lines().dropWhile { it.startsWith("# ") }

    private fun hf(name: String): Tag = ClientOutput.hfSearch(golden("hf-search-$name")).single()
    private fun lf(name: String): Tag = ClientOutput.lfSearch(golden("lf-search-$name")).single()

    private fun SearchResult.single(): Tag {
        assertThat(complete).isTrue()
        return tags.single()
    }

    private operator fun Tag.get(field: Field): String? = details[field]
    private operator fun List<Detail>.get(field: Field): String? = singleOrNull { it.field == field }?.value

    @Test
    fun mifareClassic() {
        val tag = hf("mifare-classic-1k")
        assertThat(tag).isEqualTo(
            Tag(
                Family.MIFARE_CLASSIC, "MIFARE Classic 1K", "9A 3B 5C 7D",
                details = listOf(Detail(ATQA, "00 04"), Detail(SAK, "08"), Detail(NONCE, "weak")),
            ),
        )
        val large = hf("mifare-classic-4k")
        assertThat(large.name).isEqualTo("MIFARE Classic 4K CL2")
        assertThat(large.id).isEqualTo("04 A1 B2 C3 D4 E5 F6")
        assertThat(large[MANUFACTURER]).isEqualTo("NXP Semiconductors Germany")
        assertThat(large[NONCE]).isEqualTo("hard")
        assertThat(ClientOutput.infoFor(tag)).isNull()
    }

    @Test
    fun magicCards() {
        assertThat(hf("mifare-classic-gen1a").magic).containsExactly("Gen 1a")
        val tag = hf("mifare-classic-gen4")
        assertThat(tag.magic).containsExactly("Gen 4 GTU")
        val (command, read) = checkNotNull(ClientOutput.infoFor(tag))
        assertThat(command).isEqualTo("hf mf ginfo")
        assertThat(read(golden("hf-mf-ginfo-mifare-classic-gen4"))).containsExactly(
            Detail(MODE, "MIFARE Classic mode"), Detail(UID_LENGTH, "4 byte"), Detail(GTU_MODE, "disabled"),
        )
    }

    @Test
    fun otherCardsOfTheSameStandard() {
        assertThat(hf("ntag215").family).isEqualTo(Family.ULTRALIGHT)
        assertThat(hf("ntag215").name).isEqualTo("NTAG 2xx")
        val desfire = hf("desfire-ev2")
        assertThat(desfire.family).isEqualTo(Family.DESFIRE)
        assertThat(desfire.name).isEqualTo("MIFARE DESFire EV2")
        assertThat(desfire[ATS]).isEqualTo("06 75 77 81 02 80")
        assertThat(hf("seos").family).isEqualTo(Family.SEOS)
    }

    @Test
    fun iso15693() {
        val tag = hf("iso15693-slix")
        assertThat(tag.family).isEqualTo(Family.ISO15693)
        assertThat(tag.id).isEqualTo("E0 04 01 50 12 34 56 78")
        val (command, read) = checkNotNull(ClientOutput.infoFor(tag))
        assertThat(command).isEqualTo("hf 15 info")
        val more = tag.with(read(golden("hf-15-info-iso15693-slix")))
        assertThat(more[TYPE]).isEqualTo("NXP (Philips); IC SL2 ICS2002/ICS2102 ( SLIX )")
        assertThat(more[MEMORY]).isEqualTo("112 bytes")
        assertThat(more[DSFID]).isEqualTo("00")
        assertThat(more[AFI]).isEqualTo("00")
        assertThat(read(golden("hf-15-info-iso15693-em"))[IC_REFERENCE]).isEqualTo("02")
        assertThat(hf("iso15693-em")[TYPE]).contains("EM4233")
        assertThat(read(golden("hf-15-info-iso15693-plain"))[MEMORY]).isNull()
        assertThat(hf("iso15693-plain").id).isEqualTo("E0 07 80 00 12 34 56 78")
    }

    @Test
    fun iclass() {
        val tag = hf("iclass-legacy")
        assertThat(tag.family).isEqualTo(Family.ICLASS)
        assertThat(tag.id).isEqualTo("1A 2B 3C 01 F8 FF 12 E0")
        val (command, read) = checkNotNull(ClientOutput.infoFor(tag))
        assertThat(command).isEqualTo("hf iclass info")
        val more = read(golden("hf-iclass-info-iclass-legacy"))
        assertThat(more[CREDENTIAL]).isEqualTo("iCLASS legacy")
        assertThat(more[TYPE]).isEqualTo("PicoPass 2K")
        assertThat(more[CSN_RANGE]).isEqualTo("HID range")
        assertThat(more[CONFIGURATION]).isEqualTo("12 FF FF FF 7F 1F FF 3C")
        assertThat(hf("iclass-se").family).isEqualTo(Family.ICLASS)
        assertThat(read(golden("hf-iclass-info-iclass-se"))[CREDENTIAL]).isEqualTo("iCLASS SE")
    }

    @Test
    fun lowFrequencyWithAnId() {
        val em = lf("em410x")
        assertThat(em.family).isEqualTo(Family.EM410X)
        assertThat(em.id).isEqualTo("010872E77C")
        assertThat(lf("keri").id).isEqualTo("112233")
        assertThat(lf("viking").id).isEqualTo("0001A337")
        assertThat(lf("fdx-b").id).isEqualTo("985 121004515220")
    }

    @Test
    fun lowFrequencyWithCardNumbers() {
        val hid = lf("hid-prox")
        assertThat(hid.family).isEqualTo(Family.HID_PROX)
        assertThat(hid.details).containsExactly(
            Detail(FORMAT, "HID H10301 26-bit"), Detail(FACILITY_CODE, "113"), Detail(CARD_NUMBER, "5512"),
            Detail(RAW, "000000000000002006e22b11"),
        )
        val numbers = mapOf(
            "hid-prox-48" to ("118" to "1603"), "awid" to ("15" to "259"), "indala" to ("123" to "1337"),
            "paradox" to ("96" to "40426"), "gallagher" to ("16640" to "201"),
        )
        for ((name, expected) in numbers) {
            val tag = lf(name)
            assertWithMessage(name).that(tag[FACILITY_CODE] to tag[CARD_NUMBER]).isEqualTo(expected)
            assertWithMessage(name).that(tag[RAW]).isNotEmpty()
        }
        assertThat(lf("io-prox")[RAW]).isEqualTo("00784ee03aedadc3")
        assertThat(lf("gallagher").name).isEqualTo("GALLAGHER")
    }

    @Test
    fun aChipWithoutAKnownTag() {
        assertThat(lf("t5577")).isEqualTo(Tag(Family.T55XX, "T55xx"))
    }

    @Test
    fun aChipThatImitatesATag() {
        val lines = golden("lf-search-em410x") + "[+] Chipset... T55xx"
        val tag = ClientOutput.lfSearch(lines).single()
        assertThat(tag.family).isEqualTo(Family.EM410X)
        assertThat(tag[CHIP]).isEqualTo("T55xx")
    }

    @Test
    fun noCard() {
        val nothing = SearchResult(emptyList(), complete = true)
        assertThat(ClientOutput.hfSearch(golden("hf-search-none"))).isEqualTo(nothing)
        assertThat(ClientOutput.lfSearch(golden("lf-search-none"))).isEqualTo(nothing)
        assertThat(ClientOutput.lfSearch(golden("lf-search-nothing"))).isEqualTo(nothing)
    }

    /** Seen with a MIFARE Classic on the antenna, and nothing for 125 kHz. */
    @Test
    fun anIndalaThatTheClientDoubtsIsNoTag() {
        val lines = golden("lf-search-indala").takeWhile { "Indala" !in it } + listOf(
            "[=] Odd size,  false positive?",
            "[+] Indala (len 96)  Raw: 800000000000000000000000000000000000000000000000",
            "", "[+] Valid Indala ID found!",
        )
        assertThat(ClientOutput.lfSearch(lines)).isEqualTo(SearchResult(emptyList(), complete = true))
        assertThat(ClientOutput.lfSearch(lines + "[+] Chipset... T55xx").tags).containsExactly(Tag(Family.T55XX, "T55xx"))
    }

    @Test
    fun aSearchThatStoppedEarlyDoesNotSayThatThereIsNoCard() {
        assertThat(ClientOutput.hfSearch(golden("hf-search-none").dropLast(1)).complete).isFalse()
        assertThat(ClientOutput.lfSearch(golden("lf-search-none").dropLast(1)).complete).isFalse()
        assertThat(ClientOutput.hfSearch(listOf("[!!] Communicating with Proxmark3 device failed")).complete).isFalse()
    }

    @Test
    fun severalTagsAtOnce() {
        val both = golden("hf-search-mifare-classic-1k") + golden("hf-search-iso15693-em")
        assertThat(ClientOutput.hfSearch(both).tags.map { it.family }).containsExactly(Family.MIFARE_CLASSIC, Family.ISO15693).inOrder()
    }

    @Test
    fun coloursDoNotMatter() {
        val coloured = golden("hf-search-mifare-classic-1k").map { it.replace("9A 3B 5C 7D", "\u001B[32m9A 3B 5C 7D\u001B[0m") }
        assertThat(ClientOutput.hfSearch(coloured).tags.single().id).isEqualTo("9A 3B 5C 7D")
    }

    /** Recordings of real cards. Each file must at least name a tag, or details of one. */
    @Test
    fun realCards() {
        for (name in files().map { it.nameWithoutExtension }.filter { "-real-" in it }) {
            val lines = golden(name)
            val found = when (name.substringBefore("-real-")) {
                "hf-search" -> ClientOutput.hfSearch(lines).tags
                "lf-search" -> ClientOutput.lfSearch(lines).tags
                "hf-15-info" -> ClientOutput.iso15693(lines)
                "hf-iclass-info" -> ClientOutput.iclass(lines)
                else -> ClientOutput.gen4Gtu(lines)
            }
            assertWithMessage(name).that(found).isNotEmpty()
        }
    }

    private fun files() = File(checkNotNull(javaClass.getResource("/golden")).toURI()).listFiles().orEmpty()

    @Test
    fun theFilesComeFromThePinnedClient() {
        val pinned = System.getProperty("feldmark.client").take(9)
        assertThat(files()).isNotEmpty()
        for (file in files()) assertWithMessage(file.name).that(file.readLines()[2]).startsWith("# Client: $pinned.")
    }
}
