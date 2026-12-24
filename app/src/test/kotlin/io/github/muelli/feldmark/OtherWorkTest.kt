// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.engine.FakeHost
import io.github.muelli.feldmark.parser.Detail
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.Field
import io.github.muelli.feldmark.parser.Tag
import io.github.muelli.feldmark.store.CardKey
import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The families other than MIFARE Classic, with the client's words from the golden files. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class OtherWorkTest {

    @get:Rule
    val compose = createComposeRule()

    private val folder = createTempDirectory().toFile()
    private val client = folder.resolve("client")
    private val host = FakeHost()
    private val files = FakeFiles()
    private lateinit var library: LibraryViewModel

    @Before
    fun show() {
        host.connected()
        client.mkdirs()
        library = testLibrary(folder, files, host.session)
        compose.setContent {
            MaterialTheme {
                val engine by host.session.state.collectAsState()
                CardScreen(library, engine, host.session::stop)
            }
        }
    }

    @After
    fun clean() { folder.deleteRecursively() }

    private fun open(family: Family, name: String, id: String? = null, vararg details: Detail) {
        library.save(Tag(family, name, id, details = details.toList()))
        compose.waitForIdle()
    }

    private fun answer(vararg lines: String, code: Int = 0) {
        lines.forEach { host.engine.ui.onLine(host.engine.lastId, it) }
        host.engine.finish(code)
        compose.waitForIdle()
    }

    private fun tap(text: String, inPage: Boolean = false) {
        compose.onNodeWithText(text).apply { if (inPage) performScrollTo() }.performClick()
        compose.waitForIdle()
    }

    private fun sees(text: String) { compose.onNodeWithText(text, substring = true).assertIsDisplayed() }

    private fun import(name: String, content: ByteArray) {
        val uri = Uri.parse("content://test/$name")
        files.content[uri] = ImportedFile(name, content)
        library.importDump(uri)
        compose.waitForIdle()
    }

    private val command get() = host.engine.calls.last()
    private val key get() = library.state.value.open!!.key
    private val dumps get() = library.state.value.open!!.dumps.map { it.name }

    private val raw = "000000000000002006ec0c86"
    private val badge = arrayOf(
        "[=] Checking for known tags...",
        "[+] [H10301  ] HID H10301 26-bit                FC: 118  CN: 1603  parity ( ok )",
        "[=] raw: $raw",
        "[+] Valid HID Prox ID found!",
    )
    private val chip = "[+] Chipset... T55xx"
    private val nothing = "[-] No known 125/134 kHz tags found!"

    private fun openBadge() = open(
        Family.HID_PROX, "HID Prox", null,
        Detail(Field.FORMAT, "HID H10301 26-bit"), Detail(Field.FACILITY_CODE, "118"), Detail(Field.CARD_NUMBER, "1603"), Detail(Field.RAW, raw),
    )

    @Test
    fun aBadgeGoesOnAT5577() {
        openBadge()
        sees("Format: HID H10301 26-bit")
        sees("Facility code: 118")
        tap("Write to a T5577")
        assertThat(command).isEqualTo("lf search")
        answer(nothing, chip)
        sees("It holds: no known badge")
        tap("Overwrite")
        // The user may have changed the chip while the question was open.
        assertThat(command).isEqualTo("lf search")
        answer(nothing, chip)
        assertThat(command).isEqualTo("lf hid clone -r $raw")
        answer("[+] Done!")
        assertThat(command).isEqualTo("lf search")
        answer(*badge, chip)
        sees("Card written")
    }

    @Test
    fun aChipThatDoesNotTakeTheBadgeIsReported() {
        openBadge()
        tap("Write to a T5577")
        answer(nothing, chip)
        tap("Overwrite")
        answer(nothing, chip)
        answer("[+] Done!")
        answer(nothing, chip)
        sees("Written, but the chip does not answer as this badge.")
    }

    @Test
    fun aBadgeThatIsNoT5577IsNotTouched() {
        openBadge()
        tap("Write to a T5577")
        answer(*badge)
        sees("This is not a T5577 that can be written.")
        tap("Write to a T5577")
        answer(nothing, chip)
        tap("Overwrite")
        answer(*badge, chip)
        sees("This is no longer the card that you confirmed.")
        assertThat(host.engine.calls.filter { "clone" in it }).isEmpty()
    }

    @Test
    fun emulatingABadgeEndsWithStop() {
        openBadge()
        tap("Emulate card", inPage = true)
        assertThat(command).isEqualTo("lf hid sim -r $raw")
        sees("The Proxmark now acts as this card.")
        tap("Stop")
        answer()
        sees("Emulation ended")
    }

    @Test
    fun erasingAsksFirst() {
        openBadge()
        tap("Erase a T5577", inPage = true)
        answer(*badge, chip)
        sees("Erase the T5577 on the antenna? It holds: HID Prox $raw")
        tap("Cancel")
        assertThat(library.workState.value).isNull()
        assertThat(command).isEqualTo("lf search")
        tap("Erase a T5577", inPage = true)
        answer(*badge, chip)
        tap("Erase")
        answer(*badge, chip)
        assertThat(command).isEqualTo("lf t55xx wipe")
        answer()
        answer(nothing, chip)
        sees("Chip erased")
    }

    @Test
    fun aBadgeThatTheClientCannotSendHasNoButtons() {
        open(Family.LF_OTHER, "FDX-B Animal", "0999-000000001600")
        compose.onNodeWithText("Write to a T5577").assertDoesNotExist()
        compose.onNodeWithText("Emulate card").assertDoesNotExist()
    }

    private val locked = "[!] Could not detect modulation automatically. Try setting it manually with 'lf t55xx config'"
    private val image = ("00148050" + "FF8C6500" + "5A5A5A5A" + "00000000".repeat(4) + "51243648" + "00000000E0150A481234ABCD00000000").hexToByteArray()

    @Test
    fun aLockedChipIsReadWithItsPassword() {
        open(Family.T55XX, "T55xx")
        tap("Read card")
        assertThat(command).isEqualTo("lf t55xx detect")
        answer(locked)
        sees("No T5577 answered.")

        tap("Find password and read chip", inPage = true)
        answer(locked)
        sees("trying passwords can change its contents for good")
        tap("Try passwords")
        assertThat(command).startsWith("lf t55xx chk -f ")
        assertThat(File(command.substringAfter("-f ")).readText()).isEqualTo("51243648\n000D8787\n")
        answer("[+] found valid password: [ 51243648 ]")
        assertThat(key).isEqualTo(CardKey("51243648"))
        assertThat(command).isEqualTo("lf t55xx detect -p 51243648 -o")
        answer("[=]  Block0............ 00148050 (auto detect)")
        assertThat(command).isEqualTo("lf t55xx dump -p 51243648 -o")
        client.resolve("lf-t55xx-FF8C6500-5A5A5A5A-dump.bin").writeBytes(image)
        client.resolve("lf-t55xx-FF8C6500-5A5A5A5A-dump.json").writeText("{}")
        answer()
        sees("Card read, dump saved")
        assertThat(dumps).containsExactly("lf-t55xx-FF8C6500-5A5A5A5A-dump.bin")
        assertThat(client.list()).isEmpty()
    }

    @Test
    fun aChipWithoutAPasswordIsNotAskedWithOne() {
        open(Family.T55XX, "T55xx")
        tap("Find password and read chip", inPage = true)
        answer("[=]  Block0............ 00148040 (auto detect)")
        sees("This chip answers without a password.")
        assertThat(command).isEqualTo("lf t55xx detect")
    }

    @Test
    fun aDumpWithTheWrongConfigurationIsNotKept() {
        open(Family.T55XX, "T55xx")
        // Of a command that the user typed, for another chip.
        client.resolve("lf-t55xx-11111111-dump.bin").writeBytes(image)
        tap("Read card")
        answer("[=]  Block0............ 000880E0 (auto detect)")
        client.resolve("lf-t55xx-dump.bin").writeBytes(ByteArray(48) { 0xFF.toByte() })
        answer()
        sees("The chip could not be read reliably")
        assertThat(dumps).isEmpty()
        assertThat(client.list()).asList().containsExactly("lf-t55xx-11111111-dump.bin")
    }

    @Test
    fun aChipIsReadAgainAfterAWrite() {
        open(Family.T55XX, "T55xx")
        import("chip.bin", image)
        fun write(readBack: ByteArray) {
            tap("Write newest dump to a card", inPage = true)
            answer("[=]  Block0............ 000880E0 (auto detect)")
            sees("Overwrite the T5577 on the antenna with chip.bin?")
            tap("Overwrite")
            answer("[=]  Block0............ 000880E0 (auto detect)")
            assertThat(command).startsWith("lf t55xx restore -f ")
            assertThat(File(command.substringAfter("-f ")).readBytes()).isEqualTo(image)
            answer("[=] Done!")
            // From now on it has the password of the dump.
            assertThat(command).isEqualTo("lf t55xx detect -p 51243648 -o")
            answer("[=]  Block0............ 00148050 (auto detect)")
            assertThat(key).isEqualTo(CardKey("51243648"))
            client.resolve("lf-t55xx-FF8C6500-5A5A5A5A-dump.bin").writeBytes(readBack)
            answer()
        }
        write(image)
        sees("Card written")
        assertThat(dumps).containsExactly("chip.bin")

        library.deleteKeys()
        compose.waitForIdle()
        write(ByteArray(48))
        sees("Some blocks were not written.")

        tap("Erase a T5577", inPage = true)
        assertThat(command).isEqualTo("lf t55xx detect -p 51243648 -o")
        answer("[=]  Block0............ 00148050 (auto detect)")
        tap("Erase")
        answer("[=]  Block0............ 00148050 (auto detect)")
        assertThat(command).isEqualTo("lf t55xx wipe -p 51243648")
        answer()
        answer("[=]  Block0............ 000880E0 (auto detect)")
        sees("Chip erased")
        assertThat(key).isNull()
    }

    private val csn = "1A 2B 3C 01 F8 FF 12 E0"
    private fun iclass(number: String = csn) = arrayOf("[+] iCLASS / Picopass CSN: $number ", "[+] Valid iCLASS tag / PicoPass tag found")
    private val iclassDump = ByteArray(19 * 8).also { it[8] = 0x12 }

    @Test
    fun theKeyOfAnIclassIsFoundAndUsed() {
        open(Family.ICLASS, "iCLASS / PicoPass", csn)
        compose.onNodeWithText("Read card with known key").assertIsNotEnabled()
        tap("Find key and read card")
        assertThat(command).isEqualTo("hf iclass reader")
        answer(*iclass())
        assertThat(command).startsWith("hf iclass chk -f ")
        assertThat(File(command.substringAfter("-f ")).readText()).isEqualTo("AEA684A6DAB23278\n")
        answer("[+] Searching for DEBIT key...")
        assertThat(command).endsWith("feldmark.dic --elite")
        answer("[+] Found valid key 5B 7C 62 C4 91 C1 1B 39 ")
        assertThat(command).isEqualTo("hf iclass dump -k 5B7C62C491C11B39 --elite")
        client.resolve("hf-iclass-1A2B3C01F8FF12E0-dump.bin").writeBytes(iclassDump)
        client.resolve("hf-iclass-1A2B3C01F8FF12E0-dump.json").writeText("{}")
        answer()
        sees("Card read, dump saved")
        assertThat(dumps).containsExactly("hf-iclass-1A2B3C01F8FF12E0-dump.bin")
        compose.onNodeWithText("5B7C62C491C11B39, for one site only (elite)").performScrollTo().assertIsDisplayed()

        // The key that worked comes first the next time.
        tap("Find key and read card")
        answer(*iclass())
        assertThat(command).endsWith("feldmark.dic --elite")
        tap("Stop")
        answer()
        compose.onNodeWithText("Stopped").assertIsDisplayed()
    }

    @Test
    fun aReaderGivesAwayItsSiteKey() {
        open(Family.ICLASS, "iCLASS / PicoPass", csn)
        client.resolve("iclass_mac_attack.bin").writeText("old")
        tap("Get key from a reader", inPage = true)
        assertThat(command).isEqualTo("hf iclass sim -t 2")
        sees("Hold the Proxmark to the reader")
        client.resolve("iclass_mac_attack-001.bin").writeText("new")
        answer()
        assertThat(command).isEqualTo("hf iclass loclass -f $client/iclass_mac_attack-001.bin")
        answer("[+] iCLASS format..... 5B7C62C491C11B39", "[+] Key verified ( ok )")
        sees("The key of the reader's site is saved.")
        assertThat(key).isEqualTo(CardKey("5B7C62C491C11B39", elite = true))
        assertThat(client.list()).asList().containsExactly("iclass_mac_attack.bin")

        tap("Get key from a reader", inPage = true)
        answer("[!] timeout while waiting for reply")
        sees("The reader did not give away a key.")
    }

    @Test
    fun anIclassIsCopiedWithTheKeyOfTheBlank() {
        open(Family.ICLASS, "iCLASS / PicoPass", csn)
        import("office.bin", iclassDump)
        tap("Write newest dump to a card", inPage = true)
        assertThat(command).isEqualTo("hf search")
        val blank = "AA BB CC 01 F8 FF 12 E0"
        answer(*iclass(blank))
        answer("[+] Found valid key AE A6 84 A6 DA B2 32 78 ")
        sees("Overwrite the card $blank")
        sees("Its own number and its key stay.")
        tap("Overwrite")
        answer(*iclass(blank))
        assertThat(command).matches("hf iclass restore -f \\S+/feldmark-dump\\.bin --first 6 --last 18 -k AEA684A6DAB23278")
        answer("[+] iCLASS restore successful")
        sees("Card written")
        // It is the key of the other card.
        assertThat(key).isNull()

        tap("Emulate card", inPage = true)
        assertThat(command).matches("hf iclass eload -f \\S+/feldmark-dump\\.bin")
        answer()
        assertThat(command).isEqualTo("hf iclass sim -t 3")
        tap("Stop")
        answer()
        sees("Emulation ended")
    }

    private fun vicinity(uid: String) = arrayOf("[+] UID.... $uid", "[+] Valid ISO 15693 tag found")

    @Test
    fun aSkiPassGoesOnAMagicCard() {
        val uid = "E0 04 01 50 12 34 56 78"
        val other = "E0 04 01 50 11 22 33 44"
        open(Family.ISO15693, "ISO 15693", uid)
        tap("Read card")
        assertThat(command).isEqualTo("hf 15 reader")
        answer(*vicinity(uid))
        assertThat(command).isEqualTo("hf 15 dump")
        client.resolve("hf-15-E004015012345678-dump.json").writeText("{\"x\":1}")
        client.resolve("hf-15-E004015011223344-dump.json").writeText("{}")
        answer()
        sees("Card read, dump saved")
        assertThat(dumps).containsExactly("hf-15-E004015012345678-dump.json")

        tap("Write newest dump to a card", inPage = true)
        answer(*vicinity(other))
        answer(*size(20))
        sees("Overwrite the card $other (ISO 15693) with hf-15-E004015012345678-dump.json?")
        tap("Overwrite")
        answer(*vicinity(other))
        answer(*size(20))
        assertThat(command).isEqualTo("hf 15 csetuid -u E004015012345678")
        answer("[-] tag doesn't look like a blank/magic Gen1 tag ( fail )", code = -10)
        assertThat(command).isEqualTo("hf 15 csetuid -u E004015012345678 --v2")
        answer("[+] Setting new UID ( ok )")
        assertThat(command).matches("hf 15 restore -f \\S+/feldmark-dump\\.json")
        answer("[=] Done!")
        answer(*vicinity(uid))
        sees("Card written")
    }

    private fun size(blocks: Int) = arrayOf("[+]     4 ( or 3 ) bytes/blocks x $blocks blocks", "[+]     ${4 * blocks} total bytes")
    private val slix2 = """{"Card": {"bytesperpage": "04", "pagescount": "5000"}}""".encodeToByteArray()
    private fun block(content: String) = "[=] $content | 0 | ...."
    private val old = "E0 04 01 08 12 34 56 78"
    private val new = "E0 04 01 08 11 22 33 44"
    private fun restored() = host.engine.calls.filter { "restore" in it }

    /** On the antenna is a magic card of the third kind, before or [after] it was finalised. */
    private fun third(after: Boolean = false, blocks: Int = 80) {
        assertThat(command).isEqualTo("hf 15 info")
        answer(*size(blocks))
        assertThat(command).isEqualTo("hf 15 rdbl -* -b 20")
        answer(block(if (after) "00 00 00 00" else "A5 2B 44 2C"))
        if (after) return
        assertThat(command).isEqualTo("hf 15 rdbl -* -b 21")
        answer(block("21 AE 93 00"))
    }

    private fun askForSlix2(id: String) {
        open(Family.ISO15693, "ISO 15693", old)
        import("pass.json", slix2)
        tap("Write newest dump to a card", inPage = true)
        answer(*vicinity(id))
    }

    @Test
    fun aDumpThatDoesNotFitIsNotWritten() {
        askForSlix2(new)
        answer(*size(64))
        sees("This card is too small for the dump.")
        assertThat(restored()).isEmpty()
    }

    @Test
    fun aCardThatGotSmallerIsNotCalledWritten() {
        askForSlix2(old)
        third()
        tap("Overwrite")
        answer(*vicinity(old))
        third()
        answer("[+] Finalize ( ok )")
        third(after = true, blocks = 56)
        answer("[=] Done!")
        sees("Some blocks were not written.")
    }

    @Test
    fun aMagicCardIsFinalisedBeforeItGetsContents() {
        askForSlix2(new)
        third()
        sees("This magic card takes an ID only once.")
        tap("Overwrite")
        answer(*vicinity(new))
        third()
        assertThat(command).isEqualTo("hf 15 csetuid -u E004010812345678 --v3")
        answer("[+] Setting new UID ( ok )")
        assertThat(command).isEqualTo("hf 15 cfinalize -y")
        answer("[+] Finalize ( ok )")
        third(after = true)
        assertThat(command).startsWith("hf 15 restore -f ")
        answer("[=] Done!")
        answer(*vicinity(old))
        sees("Card written")
    }

    @Test
    fun anUnfinishedCardWithTheRightNumberGetsNoContentsEither() {
        askForSlix2(old)
        third()
        sees("This magic card takes an ID only once.")
        tap("Overwrite")
        answer(*vicinity(old))
        third()
        assertThat(command).isEqualTo("hf 15 cfinalize -y")
        answer("[-] Finalize ( fail )", code = -10)
        sees("That did not work.")
        assertThat(restored()).isEmpty()
    }

    @Test
    fun aCardThatIsStillUnfinishedGetsNoContents() {
        askForSlix2(old)
        third()
        tap("Overwrite")
        answer(*vicinity(old))
        third()
        answer("[+] Finalize ( ok )")
        third()
        sees("That did not work.")
        assertThat(restored()).isEmpty()
    }

    @Test
    fun aFinishedCardIsAnOrdinaryOne() {
        askForSlix2(old)
        third(after = true)
        compose.onNodeWithText("only once", substring = true).assertDoesNotExist()
        tap("Overwrite")
        answer(*vicinity(old))
        // Another one, with the same number.
        third()
        sees("This is no longer the card that you confirmed.")
        assertThat(restored()).isEmpty()
    }

    @Test
    fun aCardThatDoesNotSayWhatItIsStaysAsItIs() {
        askForSlix2(old)
        answer(*size(80))
        answer("[!!] iso15693 command failed", code = -16)
        sees("No card found.")
        assertThat(restored()).isEmpty()
    }

    @Test
    fun aCardWithoutTheseBlocksIsAnOrdinaryOne() {
        askForSlix2(old)
        answer("[=] no answer to the question for its size")
        assertThat(command).isEqualTo("hf 15 rdbl -* -b 20")
        answer("[!!] iso15693 card returned error 16: The specified block is not available (doesn't exist).", code = -12)
        sees("Overwrite the card $old")
    }

    @Test
    fun aCardThatKeepsItsNumberKeepsItsContents() {
        open(Family.ISO15693, "ISO 15693", "E0 04 01 50 12 34 56 78")
        import("pass.json", "{}".encodeToByteArray())
        val other = vicinity("E0 04 01 50 11 22 33 44")
        tap("Write newest dump to a card", inPage = true)
        answer(*other)
        answer(*size(20))
        tap("Overwrite")
        answer(*other)
        answer(*size(20))
        repeat(2) { answer("[-] Setting new UID ( fail )", code = -10) }
        sees("This card cannot take another ID.")
        assertThat(host.engine.calls.filter { "restore" in it }).isEmpty()
    }

    private fun ntag(uid: String, vararg more: String) =
        arrayOf("[+]  UID: $uid ", "[+] Possible types:", "[+]    NTAG 2xx ", *more, "[+] Valid ISO 14443-A tag found")

    private fun ntagDump(pages: Int) = "0004040201001103".hexToByteArray().copyOf(56 + 4 * pages)

    @Test
    fun anNtagThatKeepsPagesIsSavedInPart() {
        val uid = "04 A1 B2 C3 D4 E5 F6"
        open(Family.ULTRALIGHT, "NTAG 2xx", uid)
        tap("Read card")
        assertThat(command).isEqualTo("hf 14a reader")
        answer("[+]  UID: $uid ")
        assertThat(command).isEqualTo("hf mfu dump")
        client.resolve("hf-mfu-04A1B2C3D4E5F6-dump.bin").writeBytes(ntagDump(32))
        answer("[!] Partial dump created. (32 of 135 blocks)")
        sees("The card wants a password for the other pages.")

        tap("Write newest dump to a card", inPage = true)
        answer(*ntag("04 11 22 33 44 55 66"))
        sees("This card cannot take another ID.")

        tap("Write newest dump to a card", inPage = true)
        answer(*ntag("04 11 22 33 44 55 66", "[+] Magic capabilities... NTAG21x"))
        sees("This dump is incomplete.")
        tap("Overwrite")
        answer("[+]  UID: 04 11 22 33 44 55 66 ")
        assertThat(command).matches("hf mfu restore -f \\S+/feldmark-dump\\.bin -s -e -r")
        answer("[=] Done!")
        answer("[+]  UID: $uid ")
        sees("Card written")
    }

    @Test
    fun anNtagIsEmulatedFromItsDump() {
        open(Family.ULTRALIGHT, "NTAG 2xx", "04 A1 B2 C3 D4 E5 F6")
        compose.onNodeWithText("Emulate card").assertIsNotEnabled()
        import("notes.txt", "nothing to use".encodeToByteArray())
        tap("Emulate card", inPage = true)
        sees("No dump of this card can be used here.")
        import("tag.bin", ntagDump(135))
        tap("Emulate card", inPage = true)
        assertThat(command).matches("hf mfu eload -f \\S+/feldmark-dump\\.bin")
        answer()
        assertThat(command).isEqualTo("hf mfu sim -t 7")
        tap("Stop")
        answer()
        sees("Emulation ended")
    }
}
