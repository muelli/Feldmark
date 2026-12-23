// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.parser.Detail
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.Field
import io.github.muelli.feldmark.parser.FoundKey
import io.github.muelli.feldmark.parser.KeyType
import io.github.muelli.feldmark.parser.Tag
import java.time.Instant
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CardStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val root get() = folder.root.resolve("cards")
    private val store by lazy { CardStore(root) }
    private val now = Instant.parse("2026-12-22T10:15:30Z")
    private val classic = Tag(Family.MIFARE_CLASSIC, "MIFARE Classic 1K", "9A 3B 5C 7D", listOf("Gen 1a"))

    @Test
    fun aCardSurvivesARestart() {
        val card = Card.of(classic, now).copy(name = "Büro: Tür 2", location = "Bern", notes = "first line\nname: second line\n")
        store.save(card)
        assertThat(CardStore(root).list()).containsExactly(card)
        assertThat(root.resolve("mifare_classic-9a3b5c7d/card.txt").readText()).isEqualTo(
            """
            family: MIFARE_CLASSIC
            type: MIFARE Classic 1K
            uid: 9A 3B 5C 7D
            magic: Gen 1a
            created: 2026-12-22T10:15:30Z
            name: Büro: Tür 2
            location: Bern

            """.trimIndent(),
        )
    }

    @Test
    fun aNameCannotAddLines() {
        store.save(Card.of(classic, now).copy(name = "a\nfamily: X\r\nb"))
        assertThat(store.list().single().name).isEqualTo("a family: X b")
    }

    @Test
    fun theSameTagIsTheSameCard() {
        val id = Card.idOf(classic)
        assertThat(Card.of(classic, now).id).isEqualTo(id)
        assertThat(Card.idOf(classic.copy(id = "9A 3B 5C 7E"))).isNotEqualTo(id)
        fun prox(number: String) =
            Tag(Family.LF_OTHER, "AWID", details = listOf(Detail(Field.FACILITY_CODE, "1"), Detail(Field.CARD_NUMBER, number)))
        assertThat(Card.idOf(prox("23"))).isEqualTo("awid-1-23")
        assertThat(Card.idOf(prox("23").copy(name = "Paradox"))).isEqualTo("paradox-1-23")
    }

    @Test
    fun aTagWithoutANumberIsANewCardEachTime() {
        val tag = Tag(Family.T55XX, "T55xx")
        assertThat(Card.idOf(tag)).isNull()
        assertThat(Card.of(tag, now).id).isNotEqualTo(Card.of(tag, now.plusSeconds(1)).id)
    }

    @Test
    fun theNewestCardIsFirstAndADamagedOneIsLeftAlone() {
        val old = Card.of(classic, now)
        val new = Card.of(classic.copy(id = "01 02 03 04"), now.plusSeconds(60))
        store.save(old)
        store.save(new)
        for (text in listOf("", "family: NO_SUCH_FAMILY\ntype: x\ncreated: 2026-12-22T10:15:30Z\n", "family: SEOS\ntype: x\ncreated: yesterday\n")) {
            root.resolve("damaged").apply { mkdir() }.resolve("card.txt").writeText(text)
            assertThat(store.list()).containsExactly(new, old).inOrder()
        }
        assertThat(root.resolve("damaged/card.txt").exists()).isTrue()
    }

    @Test
    fun dumpsAreNeverReplaced() {
        val card = Card.of(classic, now).also(store::save)
        val first = store.addDump(card.id, "/sdcard/Download/my dump.bin", byteArrayOf(1))
        val second = store.addDump(card.id, "my dump.bin", byteArrayOf(2, 3))
        assertThat(listOf(first.name, second.name)).containsExactly("my_dump.bin", "my_dump-2.bin").inOrder()
        assertThat(store.readDump(card.id, second.name)).isEqualTo(byteArrayOf(2, 3))
        assertThat(store.dumps(card.id).map { it.name to it.size }).containsExactly("my_dump.bin" to 1L, "my_dump-2.bin" to 2L)
        store.deleteDump(card.id, first.name)
        assertThat(store.dumps(card.id).map { it.name }).containsExactly("my_dump-2.bin")
    }

    @Test
    fun keysAddUpAndANewerOneWins() {
        val card = Card.of(classic, now).also(store::save)
        val key = FoundKey(1, KeyType.B, "B0B1B2B3B4B5")
        assertThat(store.addKeys(card.id, listOf(key))).isTrue()
        assertThat(store.addKeys(card.id, listOf(key))).isFalse()
        assertThat(store.addKeys(card.id, listOf(FoundKey(1, KeyType.A, "A0A1A2A3A4A5"), key.copy(key = "000000000001")))).isTrue()
        assertThat(store.addKeys(card.id, listOf(key), replace = false)).isFalse()
        store.addKeys(card.id, listOf(FoundKey(0, KeyType.A, "FFFFFFFFFFFF")))
        assertThat(CardStore(root).keys(card.id))
            .containsExactly(SectorKeys(0, "FFFFFFFFFFFF", null), SectorKeys(1, "A0A1A2A3A4A5", "000000000001")).inOrder()
        assertThat(root.resolve(card.id).resolve("keys.txt").readText()).isEqualTo("0 A FFFFFFFFFFFF\n1 A A0A1A2A3A4A5\n1 B 000000000001\n")
        store.deleteKeys(card.id)
        assertThat(store.keys(card.id)).isEmpty()
    }

    @Test
    fun triedKeysAddUpUntilTheKeysAreDeleted() {
        val card = Card.of(classic, now).also(store::save)
        assertThat(store.tried(card.id)).isEmpty()
        store.addTried(card.id, listOf("A0A1A2A3A4A5", "FFFFFFFFFFFF"))
        store.addTried(card.id, listOf("FFFFFFFFFFFF", "B0B1B2B3B4B5"))
        assertThat(CardStore(root).tried(card.id)).containsExactly("A0A1A2A3A4A5", "FFFFFFFFFFFF", "B0B1B2B3B4B5")
        store.deleteKeys(card.id)
        assertThat(store.tried(card.id)).isEmpty()
        store.delete(card.id)
        store.addTried(card.id, listOf("A0A1A2A3A4A5"))
        assertThat(root.list()).isEmpty()
    }

    @Test
    fun lateKeysDoNotBringADeletedCardBack() {
        val card = Card.of(classic, now).also(store::save)
        store.delete(card.id)
        assertThat(store.addKeys(card.id, listOf(FoundKey(0, KeyType.A, "FFFFFFFFFFFF")))).isFalse()
        assertThat(root.list()).isEmpty()
    }

    @Test
    fun deletingACardDeletesItsDumps() {
        val card = Card.of(classic, now).also(store::save)
        store.addDump(card.id, "dump.bin", byteArrayOf(1))
        store.delete(card.id)
        assertThat(store.list()).isEmpty()
        assertThat(root.list()).isEmpty()
    }

    @Test
    fun namesCannotLeaveTheFolder() {
        val card = Card.of(classic, now).also(store::save)
        val outside = folder.newFile("outside")
        assertThat(store.addDump(card.id, "..", byteArrayOf(1)).name).isEqualTo("file")
        for (name in listOf("../../../outside", "..", "")) {
            assertThrows(IllegalArgumentException::class.java) { store.deleteDump(card.id, name) }
            assertThrows(IllegalArgumentException::class.java) { store.delete(name) }
        }
        assertThat(outside.exists()).isTrue()
    }

    @Test
    fun aBadgeKeepsWhatACopyNeeds() {
        val details = listOf(Detail(Field.FORMAT, "HID H10301 26-bit"), Detail(Field.RAW, "2006ec0c86"), Detail(Field.CHIP, "T55xx"))
        val tag = Tag(Family.HID_PROX, "HID Prox", details = details)
        val card = Card.of(tag, now)
        assertThat(card.details).isEqualTo(details.take(2))
        store.save(card)
        assertThat(store.list()).containsExactly(card)
        // Cards from before had no details.
        assertThat(card.copy(details = emptyList(), notes = "mine").updated(tag)).isEqualTo(card.copy(notes = "mine"))
        assertThat(card.updated(tag.copy(details = emptyList())).details).isEqualTo(details.take(2))
    }

    @Test
    fun theOneKeyOfAnotherCard() {
        val card = Card.of(Tag(Family.ICLASS, "iCLASS", "1A 2B 3C 01 F8 FF 12 E0"), now)
        store.setKey(card.id, CardKey("AEA684A6DAB23278"))
        assertThat(root.exists()).isFalse()
        store.save(card)
        assertThat(store.key(card.id)).isNull()
        for (key in listOf(CardKey("AEA684A6DAB23278"), CardKey("5B7C62C491C11B39", elite = true), CardKey("51243648"), null)) {
            store.setKey(card.id, key)
            assertThat(CardStore(root).key(card.id)).isEqualTo(key)
        }
        store.setKey(card.id, CardKey("51243648"))
        store.deleteKeys(card.id)
        assertThat(store.key(card.id)).isNull()
    }
}
