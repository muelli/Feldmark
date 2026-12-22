// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.engine.FakeHost
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.Tag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class ShortcutTest {

    @get:Rule
    val compose = createComposeRule()

    private val host = FakeHost()
    private val library = testLibrary(session = host.session)
    private val shortcut = mutableStateOf<Shortcut?>(null)
    private val felt = mutableListOf<HapticFeedbackType>()
    private val haptics = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            felt += hapticFeedbackType
        }
    }

    private fun show() {
        val preferences = RuntimeEnvironment.getApplication().getSharedPreferences("test", Context.MODE_PRIVATE)
        val connect = ConnectViewModel(host.session, preferences, { null }) { true }
        val identify = IdentifyViewModel(host.session, testJournal())
        val sniff = testSniff(host.session)
        val terminal = testTerminal(host.session)
        val device = testDevice(host.session)
        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                MaterialTheme {
                    StartScreen(
                        connect, identify, library, sniff, terminal, device, onOpenLog = {},
                        shortcut = shortcut.value, onShortcut = { shortcut.value = null },
                    )
                }
            }
        }
    }

    private fun tap(new: Shortcut) {
        shortcut.value = new
        compose.waitForIdle()
        assertThat(shortcut.value).isNull()
    }

    @Test
    fun identifyStartsAtOnceWithAConnection() {
        show()
        tap(Shortcut.IDENTIFY)
        assertThat(host.engines).isEmpty()
        host.connected()
        library.save(Tag(Family.EM410X, "EM410x", "0102030405"))
        compose.waitForIdle()
        tap(Shortcut.IDENTIFY)
        assertThat(host.engine.calls.last()).isEqualTo("hf search")
        compose.onNodeWithText("Searching at 13.56 MHz").assertIsDisplayed()
    }

    @Test
    fun theCardThatWasSavedLast() {
        show()
        tap(Shortcut.NEWEST_CARD)
        compose.onNodeWithText("No saved cards yet", substring = true).assertIsDisplayed()
        library.save(Tag(Family.MIFARE_CLASSIC, "MIFARE Classic 1K", "9A 3B 5C 7D"))
        Thread.sleep(5)
        library.save(Tag(Family.EM410X, "EM410x", "0102030405"))
        library.close()
        tap(Shortcut.NEWEST_CARD)
        compose.onNodeWithText("0102030405").assertIsDisplayed()
        // The badge cannot take part in it.
        tap(Shortcut.READER)
        compose.onNodeWithText("9A 3B 5C 7D").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Cards").assertIsDisplayed()
    }

    @Test
    fun aFailedCommandCanBeFelt() {
        host.connected()
        show()
        compose.onNodeWithText("Terminal").performClick()
        host.session.execute("hf mf rdbl")
        compose.waitForIdle()
        host.engine.finish(code = -1)
        compose.waitForIdle()
        assertThat(felt).containsExactly(HapticFeedbackType.Reject)
    }

    @Test
    fun theIntentsOfTheAppIconAreKnown() {
        val app = RuntimeEnvironment.getApplication()
        val info = app.packageManager.getActivityInfo(
            checkNotNull(app.packageManager.getLaunchIntentForPackage(app.packageName)?.component), PackageManager.GET_META_DATA,
        )
        val xml = app.resources.getXml(info.metaData.getInt("android.app.shortcuts"))
        val found = mutableListOf<Shortcut?>()
        while (xml.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (xml.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && xml.name == "intent") {
                found += Shortcut.of(Intent(xml.getAttributeValue("http://schemas.android.com/apk/res/android", "action")))
            }
        }
        assertThat(found).containsExactlyElementsIn(Shortcut.entries).inOrder()
        assertThat(Shortcut.of(Intent(Intent.ACTION_MAIN))).isNull()
    }

    @Test
    fun theChoiceOfColoursIsKept() {
        val preferences = RuntimeEnvironment.getApplication().getSharedPreferences("looks", Context.MODE_PRIVATE)
        assertThat(Appearance(preferences).wallpaperColours).isTrue()
        Appearance(preferences).wallpaperColours = false
        assertThat(Appearance(preferences).wallpaperColours).isFalse()
    }
}
