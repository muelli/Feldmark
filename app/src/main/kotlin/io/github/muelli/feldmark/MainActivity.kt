// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.muelli.feldmark.log.Log

private enum class Screen { START, LOG }

class MainActivity : ComponentActivity() {
    private val logViewModel: LogViewModel by viewModels {
        viewModelFactory { initializer { LogViewModel(application) } }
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
            Screen.START -> StartScreen(onOpenLog = { screen = Screen.LOG })
            Screen.LOG -> LogScreen(logViewModel, onBack = { screen = Screen.START })
        }
    }
}

@Composable
private fun StartScreen(onOpenLog: () -> Unit) {
    Scaffold(
        bottomBar = {
            FilledTonalButton(
                onClick = onOpenLog,
                modifier = Modifier.navigationBarsPadding().padding(16.dp).fillMaxWidth().heightIn(min = 56.dp),
            ) { Text(stringResource(R.string.open_log)) }
        },
    ) { insets ->
        Column(
            modifier = Modifier.fillMaxSize().padding(insets),
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall)
            Text(stringResource(R.string.not_connected), style = MaterialTheme.typography.bodyLarge)
        }
    }
}
