// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.muelli.feldmark.log.Log

private enum class Screen { START, LOG }

class MainActivity : ComponentActivity() {
    private val logViewModel: LogViewModel by viewModels {
        viewModelFactory { initializer { LogViewModel(application) } }
    }

    private val connectViewModel: ConnectViewModel by viewModels {
        viewModelFactory {
            initializer {
                ConnectViewModel(
                    (application as FeldmarkApplication).engine.session,
                    getSharedPreferences("connection", MODE_PRIVATE),
                )
            }
        }
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Log.debug("Permission") { "notifications: $granted" }
    }

    /** The connection does not wait for the answer. Without the notification, everything else still works. */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            FeldmarkTheme(dynamicColor = true) { Screens() }
        }
    }

    @Composable
    private fun Screens() {
        var screen by rememberSaveable { mutableStateOf(Screen.START) }
        LaunchedEffect(screen) { Log.trace("Navigation") { "show $screen" } }
        BackHandler(enabled = screen != Screen.START) { screen = Screen.START }
        when (screen) {
            Screen.START -> StartScreen(
                connectViewModel,
                onOpenLog = { screen = Screen.LOG },
                onConnect = ::askForNotifications,
            )
            Screen.LOG -> LogScreen(logViewModel, onBack = { screen = Screen.START })
        }
    }
}
