// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.core.view.WindowCompat
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class MainActivityTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val lightStatusBar: Boolean
        get() = with(compose.activity.window) {
            WindowCompat.getInsetsController(this, decorView).isAppearanceLightStatusBars
        }

    @Test
    fun theStartScreenSaysThatNothingIsConnected() {
        compose.onNodeWithText("Feldmark").assertIsDisplayed()
        compose.onNodeWithText("No Proxmark connected").assertIsDisplayed()
    }

    @Test
    fun aLightThemeHasDarkStatusBarIcons() {
        assertThat(lightStatusBar).isTrue()
    }

    @Test
    @Config(qualifiers = "night")
    fun aDarkThemeHasLightStatusBarIcons() {
        assertThat(lightStatusBar).isFalse()
    }

    @Test
    fun theAppAsksOnlyForWhatTheConnectionNeeds() {
        val info = compose.activity.packageManager
            .getPackageInfo(compose.activity.packageName, PackageManager.GET_PERMISSIONS)
        val asked = info.requestedPermissions.orEmpty().filter { it.startsWith("android.") }
        assertThat(asked).containsExactly(
            "android.permission.INTERNET",
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE",
            "android.permission.CHANGE_NETWORK_STATE",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.BLUETOOTH_SCAN",
            "android.permission.BLUETOOTH_CONNECT",
        )
    }
}
