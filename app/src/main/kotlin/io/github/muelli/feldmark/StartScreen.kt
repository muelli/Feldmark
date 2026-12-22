// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
fun StartScreen(viewModel: ConnectViewModel, onOpenLog: () -> Unit) {
    val state by viewModel.state.collectAsState()
    Scaffold(
        bottomBar = {
            Column(
                modifier = Modifier.navigationBarsPadding().imePadding().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = state.address,
                    onValueChange = viewModel::setAddress,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = state.link != Link.CONNECTING,
                    label = { Text(stringResource(R.string.wifi_address)) },
                    supportingText = { Text(stringResource(R.string.wifi_address_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(onGo = { viewModel.connect() }),
                )
                Button(
                    onClick = viewModel::connect,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    enabled = state.canConnect,
                ) { Text(stringResource(R.string.connect)) }
                FilledTonalButton(onOpenLog, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.open_log))
                }
            }
        },
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).padding(horizontal = 16.dp)) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall)
            Text(
                text = stringResource(
                    when (state.link) {
                        Link.NONE -> R.string.not_connected
                        Link.CONNECTING -> R.string.connecting
                        Link.CONNECTED -> R.string.connected
                        Link.FAILED -> R.string.connection_failed
                    },
                ),
                style = MaterialTheme.typography.bodyLarge,
            )
            if (state.link == Link.CONNECTING) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(state.status) { line ->
                    Text(line, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}
