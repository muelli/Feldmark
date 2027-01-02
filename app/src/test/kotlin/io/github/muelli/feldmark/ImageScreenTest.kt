// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.engine.FakeHost
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.FoundKey
import io.github.muelli.feldmark.parser.KeyType
import io.github.muelli.feldmark.parser.Tag
import io.github.muelli.feldmark.store.CardStore
import io.github.muelli.feldmark.store.SectorKeys
import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class ImageScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val folder = createTempDirectory().toFile()
    private val host = FakeHost()
    private val cards = CardStore(folder.resolve("cards"))
    private val id = "mifare_classic-9a3b5c7d"
    private val trailer = "FFFFFFFFFFFFFF078069FFFFFFFFFFFF"
    private val dump = (listOf("9A3B5C7D8008040046656C646D61726B") + (1..63).map { if (it % 4 == 3) trailer else "%02X".format(it).repeat(16) })
        .joinToString("").hexToByteArray()
    private lateinit var library: LibraryViewModel
    private var insets by mutableStateOf(WindowInsetsCompat.CONSUMED)

    @Before
    fun openTheDump() {
        host.connected()
        library = testLibrary(folder, session = host.session)
        compose.setContent {
            MaterialTheme {
                val engine by host.session.state.collectAsState()
                DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets)) {
                    CardScreen(library, engine, host.session::stop)
                }
            }
        }
        library.save(Tag(Family.MIFARE_CLASSIC, "MIFARE Classic 1K", "9A 3B 5C 7D"))
        cards.addDump(id, "door.bin", dump)
        library.open(id)
        compose.waitForIdle()
        compose.onNodeWithText("Open").performScrollTo().performClick()
        compose.waitForIdle()
    }

    @After
    fun clean() { folder.deleteRecursively() }

    private val command get() = host.engine.calls.last()

    private fun answer(vararg lines: String, code: Int = 0) {
        lines.forEach { host.engine.ui.onLine(host.engine.lastId, it) }
        host.engine.finish(code)
        compose.waitForIdle()
    }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    private fun scrollTo(text: String) = compose.onNode(hasScrollAction()).performScrollToNode(hasText(text))

    private fun edit(old: String, new: String) {
        scrollTo(old)
        tap(old)
        compose.onNode(hasSetTextAction()).performTextReplacement(new)
        compose.waitForIdle()
    }

    private fun search(uid: String, vararg more: String, type: String = "MIFARE Classic 1K") = answer(
        "[=] ---------- ISO14443-A Information ----------", "[+]  UID: $uid   ( ONUID, re-used )", "[+] ATQA: 00 04", "[+]  SAK: 08 [2]",
        "[+] Possible types:", "[+]    $type", *more, "[+] Prng detection..... weak", "[+] Valid ISO 14443-A tag found",
    )

    private fun row(block: Int, status: String = "( ok )") = "[=]  %3d | %s| %s".format(block, "00 ".repeat(16), status)

    @Test
    fun aNewIdIsSavedAsANewDump() {
        edit("9A3B5C7D 80080400 46656C64 6D61726B", "11223344 80080400 46656C64 6D61726B")
        tap("Apply")
        compose.onNodeWithText("11223344 44080400 46656C64 6D61726B").assertIsDisplayed()
        compose.onNodeWithText("Before: 9A3B5C7D 80080400 46656C64 6D61726B").assertIsDisplayed()
        compose.onNodeWithText("1 block changed").assertIsDisplayed()
        tap("Save as new dump")
        compose.onNodeWithText("door-edited.bin").assertIsDisplayed()
        compose.onNodeWithText("1 block changed").assertDoesNotExist()
        assertThat(cards.readDump(id, "door.bin")).isEqualTo(dump)
        assertThat(cards.readDump(id, "door-edited.bin").toHexString(0, 5)).isEqualTo("1122334444")
    }

    @Test
    fun undoAndDiscard() {
        edit("01010101 01010101 01010101 01010101", "AB".repeat(16))
        compose.onNodeWithText("Undo").assertDoesNotExist()
        tap("Apply")
        tap("Undo")
        compose.onNodeWithText("1 block changed").assertDoesNotExist()
        compose.onNodeWithText("01010101 01010101 01010101 01010101").assertIsDisplayed()

        edit("01010101 01010101 01010101 01010101", "AB".repeat(16))
        tap("Apply")
        compose.onNodeWithContentDescription("Back").performClick()
        tap("Cancel")
        compose.onNodeWithText("1 block changed").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        tap("Discard")
        compose.onNodeWithText("Import dump").assertExists()
        assertThat(cards.dumps(id)).hasSize(1)
    }

    @Test
    fun theScreenSaysThatBlocksCanBeChanged() {
        compose.onNodeWithText("Tap a block to change it.").assertIsDisplayed()
    }

    /** The editor is higher than the row, so at the lower edge it opened behind the buttons. */
    @Test
    fun theEditorOfTheLowestBlockIsInView() {
        val last = "3E".repeat(4).let { "$it $it $it $it" }
        scrollTo(last)
        tap(last)
        val buttons = compose.onNodeWithText("Write to card").fetchSemanticsNode().boundsInRoot
        val apply = compose.onNodeWithText("Apply").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertThat(apply.height).isGreaterThan(100f)
        assertThat(apply.bottom).isAtMost(buttons.top)
    }

    @Test
    fun theKeyboardDoesNotHideApply() {
        val keyboard = 900
        val last = "3E".repeat(4).let { "$it $it $it $it" }
        scrollTo(last)
        tap(last)
        insets = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard)).build()
        compose.waitForIdle()
        // The handle of the cursor is another root.
        val screen = compose.onAllNodes(isRoot()).onFirst().fetchSemanticsNode().boundsInRoot
        val apply = compose.onNodeWithText("Apply").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertThat(apply.height).isGreaterThan(100f)
        assertThat(apply.bottom).isAtMost(screen.bottom - keyboard)
    }

    @Test
    fun aBlockNeedsAllItsDigits() {
        edit("01010101 01010101 01010101 01010101", "AB CD")
        compose.onNodeWithText("Apply").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("xy".repeat(16))
        compose.onNodeWithText("Apply").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("ab ".repeat(16))
        compose.onNodeWithText("Apply").assertIsEnabled()
    }

    @Test
    fun accessBitsExplainThemselvesAndInvalidOnesAreNotWritten() {
        library.editBlock(7, "A0A1A2A3A4A508778F69B0B1B2B3B4B5")
        compose.waitForIdle()
        scrollTo("A0A1A2A3 A4A50877 8F69B0B1 B2B3B4B5")
        tap("A0A1A2A3 A4A50877 8F69B0B1 B2B3B4B5")
        compose.onNodeWithText("Block 4: read and decrement values with key A or B, write and increment with key B").assertExists()
        compose.onNodeWithText("Block 7: key B changes both keys and the access bits").assertExists()

        compose.onNode(hasSetTextAction()).performTextReplacement("A0A1A2A3A4A5 000001 69 B0B1B2B3B4B5")
        tap("Apply")
        compose.onNodeWithText("The access bits in block 7 are invalid", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Write to card").assertIsNotEnabled()
        compose.onNodeWithText("Emulate card").assertIsNotEnabled()
    }

    @Test
    fun aMagicCardIsWrittenAfterAQuestion() {
        tap("Write to card")
        assertThat(command).isEqualTo("hf search")
        search("11 22 33 44", "[+] Magic capabilities... Gen 1a")
        // Nobody knows the keys of this card yet, so all of them could be stand-ins.
        compose.onNodeWithText("Overwrite the card 11 22 33 44 (Gen 1a)?", substring = true).assertIsDisplayed()
        compose.onNodeWithText("32 keys of the dump are unknown", substring = true).assertIsDisplayed()
        tap("Overwrite")
        assertThat(command).isEqualTo("hf 14a reader")
        answer("[+]  UID: 11 22 33 44 ")
        assertThat(command).startsWith("hf mf cload --1k -f ")
        val image = File(command.substringAfterLast(' '))
        assertThat(image.readBytes()).isEqualTo(dump)
        answer("[+] Card loaded 64 blocks from file")
        answer("[+]  UID: 9A 3B 5C 7D ")
        compose.onNodeWithText("Card written").assertIsDisplayed()
        compose.onNodeWithText("64 of 64 blocks written").assertIsDisplayed()
        assertThat(image.exists()).isFalse()

        // That was about the old contents.
        library.editBlock(1, "AB".repeat(16))
        compose.waitForIdle()
        compose.onNodeWithText("Card written").assertDoesNotExist()
    }

    @Test
    fun cancelWritesNothing() {
        tap("Write to card")
        search("11 22 33 44", "[+] Magic capabilities... Gen 1a")
        tap("Cancel")
        assertThat(command).isEqualTo("hf search")
        compose.onNodeWithText("Write to card").assertIsEnabled()
    }

    @Test
    fun anotherCardThanConfirmedIsNotWritten() {
        tap("Write to card")
        search("11 22 33 44", "[+] Magic capabilities... Gen 1a")
        tap("Overwrite")
        answer("[+]  UID: 55 66 77 88 ")
        compose.onNodeWithText("Nothing was written.", substring = true).assertIsDisplayed()
        assertThat(command).isEqualTo("hf 14a reader")
    }

    @Test
    fun aGen2CardIsWrittenWithItsOwnKeys() {
        val target = library.state.value.open!!.card.copy(id = "mifare_classic-11223344", uid = "11 22 33 44")
        cards.save(target)
        cards.addKeys(target.id, listOf(FoundKey(2, KeyType.B, "B0B1B2B3B4B5")))
        tap("Write to card")
        search("11 22 33 44", "[+] Magic capabilities... Gen 2 / CUID")
        tap("Overwrite")
        answer("[+]  UID: 11 22 33 44 ")
        assertThat(command).startsWith("hf mf restore --1k --ka -k ")
        val keys = File(command.substringAfter("-k ").substringBefore(' ')).readBytes().toHexString()
        assertThat(keys).isEqualTo("f".repeat(12 * 18) + "b0b1b2b3b4b5" + "f".repeat(12 * 13))
        answer(*(0..62).map { row(it) }.toTypedArray(), row(63, "( fail ) key B"), row(63, "( fail ) key A"))
        compose.onNodeWithText("63 of 64 blocks written").assertIsDisplayed()
        compose.onNodeWithText("Some blocks were not written.", substring = true).assertIsDisplayed()
    }

    @Test
    fun theCardItselfCanBeWrittenAndItsNewKeysAreSaved() {
        library.editBlock(7, "A0A1A2A3A4A5FF078069B0B1B2B3B4B5")
        tap("Write to card")
        search("9A 3B 5C 7D")
        compose.onNodeWithText("Its first block stays as it is.", substring = true).assertIsDisplayed()
        tap("Overwrite")
        answer("[+]  UID: 9A 3B 5C 7D ")
        answer(row(0, "( fail ) key B"), row(0, "( fail ) key A"), *(1..63).map { row(it) }.toTypedArray())
        answer("[+]  UID: 9A 3B 5C 7D ")
        compose.onNodeWithText("Card written").assertIsDisplayed()
        assertThat(cards.keys(id)[1]).isEqualTo(SectorKeys(1, "A0A1A2A3A4A5", "B0B1B2B3B4B5"))
    }

    @Test
    fun aGen3CardGetsItsIdFirst() {
        tap("Write to card")
        search("11 22 33 44", "[+] Magic capabilities... Gen 3 / APDU ( possibly )")
        tap("Overwrite")
        answer("[+]  UID: 11 22 33 44 ")
        assertThat(command).isEqualTo("hf mf gen3blk -d 9A3B5C7D8008040046656C646D61726B")
        answer("[+] Current block... 9A3B5C7D8008040046656C646D61726B")
        assertThat(command).startsWith("hf mf restore --1k --ka -k ")
        answer(*(1..63).map { row(it) }.toTypedArray())
        answer("[+]  UID: 11 22 33 44 ")
        compose.onNodeWithText("Written, but the card still answers with another ID.").assertIsDisplayed()
    }

    @Test
    fun cardsThatCannotTakeTheDump() {
        tap("Write to card")
        search("11 22 33 44")
        compose.onNodeWithText("This card cannot take another ID.", substring = true).assertIsDisplayed()
        tap("Write to card")
        search("11 22 33 44", "[+] Magic capabilities... Gen 1a", type = "MIFARE Mini 0.3K")
        compose.onNodeWithText("This card is too small for the dump.").assertIsDisplayed()
        tap("Write to card")
        answer("[!] No known/supported 13.56 MHz tags found")
        compose.onNodeWithText("No card found.", substring = true).assertIsDisplayed()
    }

    @Test
    fun emulationEndsWithAnotherCommand() {
        library.editBlock(1, "AB".repeat(16))
        tap("Emulate card")
        assertThat(command).startsWith("hf mf eload --1k -f ")
        // What is on the screen, saved or not.
        assertThat(File(command.substringAfterLast(' ')).readBytes()[16]).isEqualTo(0xAB.toByte())
        answer()
        assertThat(command).isEqualTo("hf mf sim --1k -u 9A3B5C7D -i")
        compose.onNodeWithText("The Proxmark now acts as this card.", substring = true).assertIsDisplayed()
        tap("Stop")
        answer()
        assertThat(command).isEqualTo("hw ping")
        answer()
        compose.onNodeWithText("Emulation ended").assertIsDisplayed()
    }

    @Test
    fun aFileThatIsNoDumpDoesNotOpen() {
        cards.addDump(id, "notes.bin", ByteArray(3))
        library.closeImage()
        library.openImage("notes.bin")
        compose.waitForIdle()
        compose.onNodeWithText("This is not a complete MIFARE Classic dump").assertIsDisplayed()
    }
}
