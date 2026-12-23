// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.Context
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.engine.EngineSession
import io.github.muelli.feldmark.engine.FakeHost
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.Tag
import io.github.muelli.feldmark.store.CardStore
import io.github.muelli.feldmark.store.Dictionary
import io.github.muelli.feldmark.store.DictionaryStore
import io.github.muelli.feldmark.store.EngagementLog
import io.github.muelli.feldmark.store.LineFile
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Files by address, without Android. */
class FakeFiles : UserFiles {
    val content = mutableMapOf<Uri, ImportedFile>()
    override fun read(source: Uri) = content[source] ?: throw IOException("gone")
    override fun write(target: Uri, content: ByteArray) { this.content[target] = ImportedFile("written", content) }
}

fun testEngagement(folder: File = createTempDirectory().toFile()) = EngagementLog(folder.resolve("engagement.log"))

/** In the tests, everything runs at once and in order. */
fun testJournal(folder: File = createTempDirectory().toFile()) =
    Journal(testEngagement(folder), CoroutineScope(SupervisorJob()), Dispatchers.Main.immediate)

fun testTerminal(session: EngineSession, folder: File = createTempDirectory().toFile()) = TerminalViewModel(
    session, LineFile(folder.resolve("history.txt")), LineFile(folder.resolve("snippets.txt"), TerminalViewModel.SNIPPETS), Dispatchers.Main.immediate,
)

fun testDevice(
    session: EngineSession,
    clock: () -> Instant = { LocalDateTime.of(2026, 12, 23, 14, 5).atZone(ZoneId.systemDefault()).toInstant() },
    offerAddress: (String) -> Unit = {},
) = DeviceViewModel(session, Dispatchers.Main.immediate, offerAddress, clock)

fun testSniff(session: EngineSession, folder: File = createTempDirectory().toFile(), files: UserFiles = FakeFiles()) =
    SniffViewModel(session, testJournal(folder), files, folder.resolve("client"), Dispatchers.Main.immediate)

fun testLibrary(
    folder: File = createTempDirectory().toFile(),
    files: UserFiles = FakeFiles(),
    session: EngineSession = FakeHost().session,
): LibraryViewModel {
    val cards = CardStore(folder.resolve("cards"))
    val dictionaries = DictionaryStore(folder.resolve("dictionaries"))
    val io = Dispatchers.Main.immediate
    val clientKeys = { name: String ->
        when (name) {
            "mfc_default_keys.dic" -> "# default\nffffffffffff\nA0A1A2A3A4A5 # MAD\n"
            "iclass_default_keys.dic" -> "AEA684A6DAB23278 # AA1\n"
            "iclass_elite_keys.dic" -> "5b7c62c491c11b39 # demo\n"
            "t55xx_default_pwds.dic" -> "51243648\n000D8787\n"
            else -> error(name)
        }
    }
    val work = CardWork(session, testJournal(folder), cards, dictionaries, folder.resolve("client"), clientKeys, CoroutineScope(SupervisorJob()), io)
    return LibraryViewModel(cards, dictionaries, files, work, { listOf(Dictionary("mfc_default_keys.dic", 2)) }, io)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class LibraryTest {

    @get:Rule
    val compose = createComposeRule()

    private val folder = createTempDirectory().toFile()
    private val files = FakeFiles()
    private val file = Uri.parse("content://test/file")
    private val tag = Tag(Family.MIFARE_CLASSIC, "MIFARE Classic 1K", "9A 3B 5C 7D")
    private lateinit var library: LibraryViewModel

    @Before
    fun show() {
        val session = FakeHost().session
        val preferences = RuntimeEnvironment.getApplication().getSharedPreferences("test", Context.MODE_PRIVATE)
        val connect = ConnectViewModel(session, preferences, { null }) { true }
        library = testLibrary(folder, files)
        compose.setContent {
            MaterialTheme {
                StartScreen(connect, IdentifyViewModel(session, testJournal()), library, testSniff(session), testTerminal(session), testDevice(session), onOpenLog = {})
            }
        }
        compose.onNodeWithText("Library").performClick()
    }

    @After
    fun clean() { folder.deleteRecursively() }

    @Test
    fun aSavedCardIsThereWithoutAProxmark() {
        compose.onNodeWithText("No saved cards yet", substring = true).assertIsDisplayed()
        library.save(tag)
        compose.onNodeWithText("Name").performTextInput("Office")
        compose.onNodeWithText("Location").performTextInput("Bern")
        compose.onNodeWithText("Notes").performTextInput("Second floor")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Office").assertIsDisplayed()

        val again = testLibrary(folder)
        compose.waitForIdle()
        val card = again.state.value.cards.single()
        assertThat(listOf(card.name, card.location, card.notes)).containsExactly("Office", "Bern", "Second floor").inOrder()
        assertThat(again.saved(tag, again.state.value.cards)).isEqualTo(card)
        compose.onNodeWithText("Office").performClick()
        compose.onNodeWithText("9A 3B 5C 7D").assertIsDisplayed()
    }

    @Test
    fun savingTheSameTagAgainKeepsTheNotes() {
        library.save(tag)
        library.edit { it.copy(notes = "mine") }
        library.close()
        library.save(tag.copy(magic = listOf("Gen 1a")))
        compose.waitForIdle()
        assertThat(library.state.value.cards).hasSize(1)
        compose.onNodeWithText("mine").assertIsDisplayed()
        compose.onNodeWithText("Magic card: Gen 1a").assertIsDisplayed()
    }

    @Test
    fun anImportedDumpShowsItsKeysAndComesBackUnchanged() {
        val dump = ByteArray(1024) { 0xFF.toByte() }
        files.content[file] = ImportedFile("card.bin", dump)
        library.save(tag)
        library.importDump(file)
        compose.onNodeWithText("card.bin").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Sector 15\nA FFFFFFFFFFFF\nB FFFFFFFFFFFF").performScrollTo().assertIsDisplayed()

        // The keys are the card's, not the file's.
        compose.onNodeWithText("Delete keys").performScrollTo().performClick()
        compose.onNodeWithText("Delete for good").performClick()
        compose.onNodeWithText("Keys").assertDoesNotExist()

        val target = Uri.parse("content://test/target")
        library.exportDump("card.bin", target)
        compose.waitForIdle()
        assertThat(files.content.getValue(target).content).isEqualTo(dump)
        compose.onNodeWithText("Exported").assertIsDisplayed()

        compose.onNodeWithText("Delete").performScrollTo().performClick()
        compose.onNodeWithText("Delete card.bin?").assertIsDisplayed()
        compose.onNodeWithText("Delete for good").performClick()
        compose.onNodeWithText("No dumps yet").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun aCardIsDeletedOnlyAfterAQuestion() {
        library.save(tag)
        compose.onNodeWithText("Delete card").performScrollTo().performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertThat(library.state.value.open).isNotNull()
        compose.onNodeWithText("Delete card").performScrollTo().performClick()
        compose.onNodeWithText("Delete for good").performClick()
        compose.onNodeWithText("No saved cards yet", substring = true).assertIsDisplayed()
        assertThat(folder.resolve("cards").list()).isEmpty()
    }

    @Test
    fun dictionariesOfTheUserAndOfTheClient() {
        files.content[file] = ImportedFile("door.dic", "A0A1A2A3A4A5\n".encodeToByteArray())
        library.importDictionary(file)
        compose.onNodeWithText("door.dic").assertIsDisplayed()
        compose.onNodeWithText("1 key").assertIsDisplayed()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("mfc_default_keys.dic"))
        compose.onNodeWithText("2 keys").assertIsDisplayed()
    }

    @Test
    fun aFileWithoutKeysIsRefused() {
        files.content[file] = ImportedFile("photo.jpg", byteArrayOf(1, 2, 3))
        library.importDictionary(file)
        compose.onNodeWithText("There is no key in this file", substring = true).assertIsDisplayed()
        assertThat(library.state.value.dictionaries).isEmpty()
    }

    @Test
    fun aFileThatCannotBeReadIsNoCrash() {
        library.importDictionary(file)
        compose.onNodeWithText("That did not work", substring = true).assertIsDisplayed()
    }
}
