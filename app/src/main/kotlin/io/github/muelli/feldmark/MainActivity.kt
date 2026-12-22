// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import io.github.muelli.feldmark.pm3.Pm3Client
import java.io.File

private enum class Screen { START, LOG }

class MainActivity : ComponentActivity() {
    private val logViewModel: LogViewModel by viewModels {
        viewModelFactory { initializer { LogViewModel(application) } }
    }

    private val connectViewModel: ConnectViewModel by viewModels {
        viewModelFactory {
            initializer {
                ConnectViewModel(
                    ClientPm5(Pm3Client.get(File(noBackupFilesDir, "client"))),
                    getSharedPreferences("connection", MODE_PRIVATE),
                )
            }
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
            Screen.START -> StartScreen(connectViewModel, onOpenLog = { screen = Screen.LOG })
            Screen.LOG -> LogScreen(logViewModel, onBack = { screen = Screen.START })
        }
    }
}
