// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

/** How the app looks. */
class Appearance(private val preferences: SharedPreferences) {
    private var stored by mutableStateOf(preferences.getBoolean(WALLPAPER, true))

    /** The colours come from the wallpaper, otherwise from the app's own palette. */
    var wallpaperColours: Boolean
        get() = stored
        set(value) {
            stored = value
            preferences.edit { putBoolean(WALLPAPER, value) }
        }

    private companion object {
        const val WALLPAPER = "wallpaper-colours"
    }
}
