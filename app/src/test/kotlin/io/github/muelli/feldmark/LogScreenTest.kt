// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.log.LogFiles
import io.github.muelli.feldmark.log.LogLevel
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class LogScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val app: Application get() = compose.activity.application

    private fun recorded() = LogFiles.read(LogStorage(app).dir, 1000)

    /** The log on this screen can name a tap on the button too. */
    private val export get() = compose.onNode(hasText("Export") and hasClickAction())

    private fun waitForText(text: String, count: Int) = compose.waitUntil(10_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size == count
    }

    @Test
    fun theUiTracesNavigationAndTheViewerShowsIt() {
        compose.onNodeWithText("View log").performClick()
        waitForText("show START", 1)
        assertThat(recorded().filter { it.tag == "Navigation" }.map { it.message })
            .containsAtLeast("show START", "show LOG").inOrder()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("No Proxmark connected").assertIsDisplayed()
    }

    @Test
    fun levelAndSearchNarrowTheList() {
        Log.trace("Test") { "apple detail" }
        Log.warn("Test") { "apple warning" }
        Log.warn("Test") { "pear warning" }
        compose.onNodeWithText("View log").performClick()
        waitForText("apple", 2)
        compose.onNodeWithText("Search").performTextInput("APPLE w")
        waitForText("pear warning", 0)
        waitForText("apple warning", 1)
        waitForText("apple detail", 0)
        compose.onNodeWithText("Error").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("No matching entries").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun aDebugBuildRecordsTraceAndTheSwitchChangesIt() {
        compose.onNodeWithText("View log").performClick()
        compose.onNodeWithText("Record every detail").assertIsOn().performClick()
        compose.waitForIdle()
        assertThat(Log.level).isEqualTo(LogLevel.INFO)
        assertThat(LogStorage(app).level).isEqualTo(LogLevel.INFO)
    }

    @Test
    fun theExportDialogRedactsUnlessToldOtherwise() {
        compose.onNodeWithText("View log").performClick()
        export.performClick()
        compose.onNodeWithText("Redact keys and dumps").assertIsOn().performClick()
        compose.onNodeWithText("The file will contain keys", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        export.performClick()
        compose.onNodeWithText("Redact keys and dumps").assertIsOn()
    }

    @Test
    fun aRedactedExportHoldsNoKey() {
        Log.info("Test") { "found valid key [ A0A1A2A3A4A5 ]" }
        val target = Uri.parse("content://test/log.zip")
        val out = ByteArrayOutputStream()
        shadowOf(app.contentResolver).registerOutputStream(target, out)
        val viewModel = LogViewModel(app)
        viewModel.export(target, redact = true)
        compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            viewModel.state.value.export != null
        }
        assertThat(viewModel.state.value.export).isEqualTo(ExportResult.DONE)
        val text = ZipInputStream(out.toByteArray().inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.map { zip.readBytes().decodeToString() }.joinToString()
        }
        assertThat(text).contains("found valid key")
        assertThat(text).doesNotContain("A0A1A2")
    }

    @Test
    fun logcatNeverGetsAKey() {
        Log.info("Test") { "found valid key [ A0A1A2A3A4A5 ]" }
        assertThat(recorded().last().message).contains("A0A1A2A3A4A5")
        val lines = ShadowLog.getLogsForTag("Feldmark/Test").map { it.msg }
        assertThat(lines).hasSize(1)
        assertThat(lines.single()).doesNotContain("A0A1A2")
    }
}
