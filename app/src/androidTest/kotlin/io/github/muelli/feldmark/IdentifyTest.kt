// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.engine.Link
import io.github.muelli.feldmark.log.LogFiles
import io.github.muelli.feldmark.parser.Detail
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.Field
import io.github.muelli.feldmark.parser.Tag
import io.github.muelli.feldmark.replay.Recording
import io.github.muelli.feldmark.replay.ReplayServer
import io.github.muelli.feldmark.store.Card
import io.github.muelli.feldmark.store.CardKey
import io.github.muelli.feldmark.store.SectorKeys
import org.junit.After
import org.junit.Rule
import org.junit.Test

/** From the address to the result, with the real client and a recorded Proxmark. */
class IdentifyTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private lateinit var proxmark: ReplayServer

    /** Most recordings have no answer to `hw version`, which the app asks after connecting. An old Proxmark could be as silent. */
    private val unknown get() = proxmark.unknown.filter { it.command != 0x0107 }
    private val session get() = (compose.activity.application as FeldmarkApplication).engine.session

    /** The session belongs to the app, so its state would reach the next test. */
    @After
    fun disconnect() {
        if (session.state.value.link != Link.NONE) session.disconnect()
        proxmark.close()
    }

    /** Not over the button: it asks for the notification permission, and that dialog would cover the app. */
    private fun connect(recording: String) {
        proxmark = ReplayServer(Recording.load("1a6737804/$recording"))
        session.connect(proxmark.address)
        waitUntilIdle()
        compose.onNodeWithText("Connected").assertIsDisplayed()
    }

    private fun waitUntilIdle() = compose.waitUntil(60_000) {
        session.state.value.let { it.link == Link.CONNECTED && !it.running }
    }

    @Test
    fun aSearchWithoutACardFindsNothing() = searchWithoutACard("hf-search-none")

    /** The replies of a real Proxmark 5 instead of the simulated ones. */
    @Test
    fun theSameWithARealProxmark() = searchWithoutACard("hf-search-none-real")

    private fun searchWithoutACard(recording: String) {
        connect(recording)
        compose.onNodeWithText("Terminal").performClick()

        // Twice, because the replay has to start again.
        repeat(2) {
            compose.onNodeWithText("Command").performTextReplacement("hf sear")
            compose.waitUntil(10_000) { compose.onAllNodes(hasText("search")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("search").performClick()
            compose.onNodeWithText("Run").performClick()
            compose.waitUntil(60_000) { session.state.value.lines.any { "No known/supported 13.56 MHz tags found" in it } }
            waitUntilIdle()
            compose.onAllNodes(hasText("No known/supported 13.56 MHz tags found", substring = true)).onLast().assertIsDisplayed()
        }
        assertThat(unknown).isEmpty()
        assertThat(proxmark.similar).isEmpty()
    }

    @Test
    fun oneTapNamesTheCardsOnBothFrequencies() {
        connect("identify-two-cards")
        compose.onNodeWithText("Identify").performClick()
        compose.waitUntil(120_000) { compose.onAllNodes(hasText("Found")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("ISO 15693").assertIsDisplayed()
        compose.onNodeWithText("E0 04 01 50 12 34 56 78").assertIsDisplayed()
        compose.onNodeWithText("112 bytes", substring = true).assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("0102030405"))
        compose.onNodeWithText("EM410x").assertIsDisplayed()
        assertThat(unknown).isEmpty()
        assertThat(proxmark.similar).isEmpty()

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("E0 04 01 50 12 34 56 78"))
        compose.onAllNodes(hasText("Save card")).onFirst().performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Import dump")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Delete card").performScrollTo().performClick()
        compose.onNodeWithText("Delete for good").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Library")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun aLossIsNoticedWithoutACommand() {
        proxmark = ReplayServer(Recording.load("1a6737804/hf-search-none"))
        session.connect(proxmark.address.replace("127.0.0.1", "127.1"))
        waitUntilIdle()
        val log = LogFiles.read(LogStorage(compose.activity).dir, 5000)
        assertThat(log.map { it.message }).contains("keepalive on 1 connection(s)")
        // Longer than the time between two checks.
        Thread.sleep(5_000)
        assertThat(session.state.value.link).isEqualTo(Link.CONNECTED)
        proxmark.close()
        compose.waitUntil(20_000) { session.state.value.link == Link.LOST }
        waitForText("Connection lost")
        assertThat(unknown).isEmpty()
    }

    @Test
    fun theSettingsAreReadAndChanged() {
        connect("device")
        compose.onNodeWithText("Device").performClick()
        waitForText("80 %")
        waitUntilIdle()
        // The simulated one has no real firmware.
        compose.onNodeWithText("is not the one that Feldmark expects", substring = true).assertIsDisplayed()
        val list = compose.onNode(hasScrollAction())
        list.performScrollToNode(hasText("Paired devices"))
        list.performScrollToNode(hasText("5 min"))
        compose.onNodeWithText("Never").assertIsSelected()
        compose.onNodeWithText("5 min").performClick()
        waitForText("Saved on the Proxmark")
        compose.onNodeWithText("5 min").assertIsSelected()
        assertThat(unknown).isEmpty()
        assertThat(proxmark.similar).isEmpty()
    }

    private fun waitForText(text: String) =
        compose.waitUntil(120_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    /** The attacks are the client's own. Only the card and the reader are simulated. */
    @Test
    fun keysFromAReaderAndFromTheCard() {
        val app = compose.activity.application as FeldmarkApplication
        val tag = Tag(Family.MIFARE_CLASSIC, "MIFARE Classic 1K", "9A 3B 5C 7D")
        val id = checkNotNull(Card.idOf(tag))
        try {
            connect("classic-keys")
            // The recording has no search, so this stands in for Save after one. It gets the activity's own view model.
            compose.runOnUiThread { ViewModelProvider(compose.activity)[LibraryViewModel::class.java].save(tag) }
            waitForText("Get keys from a reader")

            compose.onNodeWithText("Get keys from a reader").performClick()
            waitForText("2 of 32 keys known")
            compose.onNodeWithText("Stop").performClick()
            waitForText("Ended. The keys that the reader used are saved.")
            assertThat(app.cards.keys(id))
                .containsExactly(SectorKeys(1, "5EC2E7000001", null), SectorKeys(2, null, "5EC2E7000002")).inOrder()

            compose.onNodeWithText("Find keys and read card").performClick()
            waitForText("Card read, dump saved")
            compose.onNodeWithText("32 of 32 keys known").assertIsDisplayed()
            assertThat(app.cards.keys(id)[1]).isEqualTo(SectorKeys(1, "5EC2E7000001", "5EC2E700000B"))
            val dump = app.cards.dumps(id).single()
            assertThat(dump.name).isEqualTo("hf-mf-9A3B5C7D-dump.bin")
            assertThat(app.cards.readDump(id, dump.name).copyOfRange(16, 32)).isEqualTo(ByteArray(16) { 1 })
            assertThat(unknown).isEmpty()
            // For hf mf sim, the client sends random memory after a short UID. The recorded lists of keys are longer.
            assertThat(proxmark.similar.map { it.command } - setOf(0x0610, 0x0625)).isEmpty()
        } finally {
            app.cards.delete(id)
        }
    }

    /** On a simulated magic card of the first kind. */
    @Test
    fun anEditedDumpIsWrittenAndEmulated() {
        val app = compose.activity.application as FeldmarkApplication
        val tag = Tag(Family.MIFARE_CLASSIC, "MIFARE Classic 1K", "9A 3B 5C 7D")
        val id = checkNotNull(Card.idOf(tag))
        // The contents of the simulated card "mifare-classic-keys".
        val blocks = MutableList(64) { if (it % 4 == 3) "FFFFFFFFFFFFFF078069FFFFFFFFFFFF" else "%02X".format(it).repeat(16) }
        blocks[0] = "9A3B5C7D8008040046656C646D61726B"
        blocks[3] = "A0A1A2A3A4A57F078869B0B1B2B3B4B5"
        blocks[7] = "5EC2E70000017F0788695EC2E700000B"
        blocks[11] = "FFFFFFFFFFFF7F0788695EC2E7000002"
        try {
            connect("write-emulate")
            val library = ViewModelProvider(compose.activity)[LibraryViewModel::class.java]
            compose.runOnUiThread { library.save(tag) }
            waitForText("No dumps yet")
            app.cards.addDump(id, "card.bin", blocks.joinToString("").hexToByteArray())
            compose.runOnUiThread { library.open(id) }
            waitForText("card.bin")
            compose.onNodeWithText("Open").performScrollTo().performClick()
            waitForText("Sector 0")

            compose.onNodeWithText("01010101 01010101 01010101 01010101").performClick()
            compose.onNode(hasSetTextAction()).performTextReplacement("FE".repeat(16))
            compose.onNodeWithText("Apply").performClick()
            compose.onNodeWithText("1 block changed").assertIsDisplayed()

            compose.onNodeWithText("Write to card").performClick()
            waitForText("Overwrite the card 11 22 33 44 (Gen 1a)?")
            compose.onNodeWithText("Overwrite").performClick()
            waitForText("Card written")
            compose.onNodeWithText("64 of 64 blocks written").assertIsDisplayed()

            compose.onNodeWithText("Emulate card").performClick()
            waitForText("The Proxmark now acts as this card.")
            compose.onNodeWithText("Stop").performClick()
            waitForText("Emulation ended")
            assertThat(unknown).isEmpty()
            // For hf mf sim, the client sends random memory after a short UID.
            assertThat(proxmark.similar.filter { it.command != 0x0610 }).isEmpty()
        } finally {
            app.cards.delete(id)
        }
    }

    /** With a saved card for [tag]. The recordings start after the search that would have found it. */
    private fun withCard(recording: String, tag: Tag, test: (app: FeldmarkApplication, id: String) -> Unit) {
        val app = compose.activity.application as FeldmarkApplication
        val id = checkNotNull(Card.idOf(tag))
        try {
            connect(recording)
            compose.runOnUiThread { ViewModelProvider(compose.activity)[LibraryViewModel::class.java].save(tag) }
            waitForText("No dumps yet")
            test(app, id)
            assertThat(unknown).isEmpty()
            assertThat(proxmark.similar).isEmpty()
        } finally {
            app.cards.delete(id)
        }
    }

    @Test
    fun aHidBadgeIsCopiedToAT5577() {
        val tag = Tag(Family.HID_PROX, "HID Prox", details = listOf(Detail(Field.RAW, "000000000000002006ec0c86")))
        withCard("hid-clone", tag) { _, _ ->
            compose.onNodeWithText("Write to a T5577").performClick()
            waitForText("It holds: no known badge")
            compose.onNodeWithText("Overwrite").performClick()
            waitForText("Card written")
        }
    }

    @Test
    fun theKeyOfAnIclassIsFoundAndTheCardRead() =
        withCard("iclass-dump", Tag(Family.ICLASS, "iCLASS / PicoPass", "1A 2B 3C 01 F8 FF 12 E0")) { app, id ->
            compose.onNodeWithText("Find key and read card").performClick()
            waitForText("Card read, dump saved")
            assertThat(app.cards.key(id)).isEqualTo(CardKey("AEA684A6DAB23278"))
            val dump = app.cards.dumps(id).single()
            assertThat(dump.name).isEqualTo("hf-iclass-1A2B3C01F8FF12E0-dump.bin")
            assertThat(app.cards.readDump(id, dump.name).copyOfRange(56, 64)).isEqualTo(ByteArray(8) { 7 })
        }

    @Test
    fun aVicinityCardIsRead() =
        withCard("iso15693-dump", Tag(Family.ISO15693, "ISO 15693", "E0 04 01 50 12 34 56 78")) { app, id ->
            compose.onNodeWithText("Read card").performClick()
            waitForText("Card read, dump saved")
            val dump = app.cards.dumps(id).single()
            assertThat(dump.name).isEqualTo("hf-15-E004015012345678-dump.json")
            assertThat(app.cards.readDump(id, dump.name).decodeToString()).contains("1B1B1B1B")
        }

    @Test
    fun aSniffShowsTheKeyOfTheReader() {
        connect("sniff-classic")
        compose.onNodeWithText("Sniff").performClick()
        compose.onNodeWithText("Start").performClick()
        compose.waitUntil(60_000) { session.state.value.lines.any { "Press" in it } }
        compose.onNodeWithText("Stop").performClick()
        waitForText("Recorded")
        compose.onNodeWithText("A0A1A2A3A4A5").assertIsDisplayed()
        val sniff = ViewModelProvider(compose.activity)[SniffViewModel::class.java].state.value
        assertThat(sniff.keys).containsExactly("A0A1A2A3A4A5", "3B7E4FD575AD")
        assertThat(sniff.frames.mapNotNull { it.plain }).contains("30 00 02 A8")
        assertThat(sniff.trace).hasLength(742)
        assertThat(unknown).isEmpty()
        assertThat(proxmark.similar).isEmpty()

        // The engagement log has it all.
        compose.onNodeWithText("Library").performClick()
        compose.onNodeWithText("Engagement log").performClick()
        waitForText("mifare classic: done, ${sniff.frames.size} messages, keys: 2")
        compose.onNodeWithText("hf mf list").assertIsDisplayed()
    }

    @Test
    fun theButtonOfTheProxmarkEndsAnIclassSniff() {
        connect("sniff-iclass")
        compose.onNodeWithText("Sniff").performClick()
        compose.onNodeWithText("iCLASS").performClick()
        compose.onNodeWithText("Start").performClick()
        waitForText("Recorded")
        compose.onNodeWithText("AEA684A6DAB23278").assertIsDisplayed()
        assertThat(unknown).isEmpty()
        assertThat(proxmark.similar).isEmpty()
    }
}
