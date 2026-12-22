// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.github.muelli.feldmark.engine.FakeHost
import io.github.muelli.feldmark.parser.Detail
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.Field
import io.github.muelli.feldmark.parser.KeyType
import io.github.muelli.feldmark.parser.Tag
import io.github.muelli.feldmark.store.CardStore
import io.github.muelli.feldmark.parser.FoundKey
import java.io.File
import java.time.ZoneOffset
import java.util.TimeZone
import kotlin.io.path.createTempDirectory
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Draws every tab and a card with invented contents, in all looks. The pictures go to `build/screenshots`, and
 * scripts/store-screenshots.sh takes those for the stores from there. On each, a control has to have a name and to be large enough.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class ScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val folder = createTempDirectory().toFile()
    private val host = FakeHost()
    private val classic = Tag(Family.MIFARE_CLASSIC, "MIFARE Classic 1K", "9A 3B 5C 7D", details = listOf(Detail(Field.ATQA, "00 04"), Detail(Field.SAK, "08")))
    private val badge = Tag(Family.EM410X, "EM410x", "0102030405")
    private val zone = TimeZone.getDefault()

    @Before
    fun fixedZone() = TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.UTC))

    @After
    fun clean() {
        TimeZone.setDefault(zone)
        folder.deleteRecursively()
    }

    @Test
    fun light() = everyScreen("en-light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = everyScreen("en-dark")

    @Test
    @Config(qualifiers = "+de")
    fun german() = everyScreen("de-light")

    @Test
    @Config(qualifiers = "w1280dp-h800dp-240dpi")
    fun tablet() = everyScreen("en-tablet")

    @Test
    @Config(qualifiers = "+de", fontScale = 2f)
    fun germanWithLargeText() = everyScreen("de-large")

    /** The bytes of a card would come in the wrong order. */
    @Test
    @Config(qualifiers = "+ar")
    fun arabicPhonesShowBytesFromLeftToRight() {
        lateinit var direction: LayoutDirection
        compose.setContent { direction = LocalLayoutDirection.current }
        compose.waitForIdle()
        assertThat(direction).isEqualTo(LayoutDirection.Ltr)
    }

    private fun everyScreen(look: String) {
        val library = testLibrary(folder, session = host.session)
        for (tag in listOf(badge, classic)) library.save(tag)
        val id = checkNotNull(library.state.value.open).card.id
        library.edit { it.copy(name = "Visitor", location = "Front desk") }
        CardStore(folder.resolve("cards")).run {
            addKeys(id, (0..15).flatMap { listOf(FoundKey(it, KeyType.A, "A0A1A2A3A4A5"), FoundKey(it, KeyType.B, "FFFFFFFFFFFF")) })
            addDump(id, "hf-mf-9A3B5C7D-dump.bin", ByteArray(1024))
        }
        folder.walk().filter { it.isFile }.forEach { it.setLastModified(1_790_000_000_000) }
        library.close()
        host.connected()
        val identify = IdentifyViewModel(host.session, testJournal())
        val connect = ConnectViewModel(host.session, context.getSharedPreferences("test", Context.MODE_PRIVATE), { null }) { true }
        compose.setContent {
            FeldmarkTheme {
                StartScreen(
                    connect, identify, library, testSniffOnce, testTerminalOnce, testDeviceOnce, onOpenLog = {},
                    appSettings = { SwitchRow(R.string.log_record_trace, false) {} },
                )
            }
        }

        tap(R.string.identify)
        answer(
            "[+]  UID: 9A 3B 5C 7D   ( ONUID, re-used )", "[+] ATQA: 00 04", "[+]  SAK: 08 [2]",
            "[+] Possible types:", "[+]    MIFARE Classic 1K", "[+] Prng detection..... weak",
            "[+] Valid ISO 14443-A tag found",
        )
        answer("[=] Checking for known tags...", "[+] EM 410x ID 0102030405", "[+] Valid EM410x ID found!")
        shoot(look, "1-scan")

        library.open(id)
        shoot(look, "2-card")
        library.close()

        tap(R.string.tab_sniff)
        tap(R.string.sniff_start)
        answer()
        answer(*golden("hf-mf-list"))
        while (host.session.state.value.running) answer()
        shoot(look, "3-sniff")

        tap(R.string.tab_library)
        shoot(look, "4-library")

        tap(R.string.tab_terminal)
        testTerminalOnce.run("clear")
        testTerminalOnce.run("hf mf rdbl --blk 0 -k FFFFFFFFFFFF")
        answer(
            "[=]   # | sector 00 / 0x00                                | ascii",
            "[=]   0 | 9A 3B 5C 7D 80 08 04 00 46 65 6C 64 6D 61 72 6B | .;\\}....Feldmark",
        )
        testTerminalOnce.setLine("hf mf ")
        shoot(look, "5-terminal")

        tap(R.string.tab_device)
        for (file in listOf("hw-status-module", "hw-version", "pm5-bwm-ble-pairing", "pm5-bwm-wifi-on", "pm5-bwm-idle-set")) answer(*golden(file))
        shoot(look, "6-device")
    }

    private val testSniffOnce by lazy { testSniff(host.session, folder) }
    private val testTerminalOnce by lazy { testTerminal(host.session, folder) }
    private val testDeviceOnce by lazy { testDevice(host.session) }

    /** From the tests of `:parser`. */
    private fun golden(name: String): Array<String> =
        File("../parser/src/test/resources/golden/$name.txt").readLines().dropWhile { it.startsWith("#") }.toTypedArray()

    private fun tap(text: Int) {
        compose.onNodeWithText(context.getString(text)).performClick()
        compose.waitForIdle()
    }

    private fun answer(vararg lines: String) {
        compose.waitForIdle()
        lines.forEach { host.engine.ui.onLine(host.engine.lastId, it) }
        host.engine.finish()
        compose.waitForIdle()
    }

    private fun shoot(look: String, name: String) {
        // Until the traces of the last tap are gone.
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        val file = File("build/screenshots/$look/$name.png")
        file.parentFile?.mkdirs()
        val picture = compose.onRoot().captureToImage().asAndroidBitmap()
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        for (node in compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()) {
            val where = "$look $name: ${node.config}"
            assertWithMessage(where).that(label(node)).isNotEmpty()
            // Half a row at the edge of a list is fine.
            val smallest = 48 * context.resources.displayMetrics.density - 1
            val size = maxOf(node.touchBoundsInRoot.height, node.layoutInfo.height.toFloat())
            assertWithMessage(where).that(size).isAtLeast(smallest)
        }
    }

    private fun label(node: SemanticsNode): String = listOfNotNull(
        node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text },
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(),
        node.config.getOrNull(SemanticsActions.OnClick)?.label,
    ).joinToString("")
}
