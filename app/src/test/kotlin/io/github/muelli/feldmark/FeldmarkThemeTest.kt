// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.Context
import android.view.ContextThemeWrapper
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class FeldmarkThemeTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun roles(s: ColorScheme): List<Color> = listOf(
        s.primary, s.onPrimary, s.primaryContainer, s.secondary, s.tertiary, s.error,
        s.background, s.surface, s.onSurface, s.onSurfaceVariant, s.outlineVariant, s.surfaceContainer,
    )

    private fun schemeOf(dynamicColor: Boolean): ColorScheme {
        lateinit var scheme: ColorScheme
        compose.setContent { FeldmarkTheme(dynamicColor) { scheme = MaterialTheme.colorScheme } }
        compose.waitForIdle()
        return scheme
    }

    @Test
    fun withoutWallpaperColoursTheThemeIsTheFixedScheme() {
        assertThat(roles(schemeOf(dynamicColor = false))).isEqualTo(roles(FeldmarkColors.light))
    }

    @Test
    @Config(qualifiers = "night")
    fun theNightUsesTheDarkScheme() {
        assertThat(roles(schemeOf(dynamicColor = false))).isEqualTo(roles(FeldmarkColors.dark))
    }

    @Test
    fun wallpaperColoursReplaceTheFixedScheme() {
        lateinit var scheme: ColorScheme
        lateinit var wallpaper: ColorScheme
        compose.setContent {
            FeldmarkTheme(dynamicColor = true) {
                scheme = MaterialTheme.colorScheme
                wallpaper = dynamicLightColorScheme(LocalContext.current)
            }
        }
        compose.waitForIdle()
        assertThat(roles(scheme)).isEqualTo(roles(wallpaper))
    }

    @Test
    fun theMotionIsExpressive() {
        lateinit var motion: MotionScheme
        compose.setContent { FeldmarkTheme { motion = MaterialTheme.motionScheme } }
        compose.waitForIdle()
        assertThat(motion.defaultSpatialSpec<Float>())
            .isEqualTo(MotionScheme.expressive().defaultSpatialSpec<Float>())
        // The check must tell the two apart.
        assertThat(motion.defaultSpatialSpec<Float>())
            .isNotEqualTo(MotionScheme.standard().defaultSpatialSpec<Float>())
    }

    private fun windowBackground(): Int {
        val themed = ContextThemeWrapper(context, R.style.Theme_Feldmark)
        val attributes = themed.obtainStyledAttributes(intArrayOf(android.R.attr.windowBackground))
        return attributes.getColor(0, 0).also { attributes.recycle() }
    }

    @Test
    fun theWindowBehindTheFirstFrameIsLightByDay() {
        assertThat(windowBackground()).isEqualTo(FeldmarkColors.light.background.toArgb())
    }

    @Test
    @Config(qualifiers = "night")
    fun theWindowBehindTheFirstFrameIsDarkAtNight() {
        assertThat(windowBackground()).isEqualTo(FeldmarkColors.dark.background.toArgb())
    }
}
