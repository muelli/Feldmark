// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.annotation.StringRes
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.muelli.feldmark.engine.EngineService
import io.github.muelli.feldmark.engine.EngineState
import io.github.muelli.feldmark.engine.Link
import io.github.muelli.feldmark.pm3.Pm3Client
import io.github.muelli.feldmark.transport.FoundProxmark

/**
 * [onConnect] is called before a connection starts. [onSearch] looks for Proxmarks in Bluetooth range.
 * [onUsb] connects to the one on the USB port.
 */
@Composable
fun StartScreen(
    viewModel: ConnectViewModel,
    onOpenLog: () -> Unit,
    onConnect: () -> Unit = {},
    onSearch: () -> Unit = {},
    onUsb: () -> Unit = {},
) {
    val found by viewModel.found.collectAsState()
    val engine by viewModel.engine.collectAsState()
    val connect = {
        onConnect()
        viewModel.connect()
    }
    Scaffold(
        bottomBar = {
            Column(
                modifier = Modifier.navigationBarsPadding().imePadding().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    found != null -> WideTonalButton(R.string.cancel, viewModel::endSearch)
                    engine.link == Link.CONNECTED -> CommandControls(viewModel, engine)
                    else -> ConnectControls(viewModel, engine, connect, onSearch, onUsb)
                }
                WideTonalButton(R.string.open_log, onOpenLog)
            }
        },
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).padding(horizontal = 16.dp)) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall)
            Text(if (found == null) statusText(engine) else stringResource(R.string.bluetooth_searching), style = MaterialTheme.typography.bodyLarge)
            if (found != null || engine.running || engine.link == Link.CONNECTING || engine.link == Link.RECONNECTING) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
            }
            val list = found
            if (list == null) {
                Output(engine.lines, Modifier.fillMaxWidth().weight(1f))
            } else {
                Found(list, Modifier.fillMaxWidth().weight(1f)) {
                    onConnect()
                    viewModel.connect(it)
                }
            }
        }
    }
}

@Composable
private fun statusText(engine: EngineState): String = when (engine.link) {
    Link.NONE -> stringResource(R.string.not_connected)
    Link.CONNECTING -> stringResource(R.string.connecting)
    Link.RECONNECTING -> stringResource(R.string.reconnecting)
    Link.CONNECTED -> if (engine.stopping) stringResource(R.string.stopping) else stringResource(R.string.connected)
    Link.FAILED -> stringResource(R.string.connection_failed)
    Link.NOT_PAIRED -> stringResource(R.string.not_paired)
    Link.LOST -> stringResource(R.string.connection_lost)
}

@Composable
private fun ConnectControls(
    viewModel: ConnectViewModel,
    engine: EngineState,
    onConnect: () -> Unit,
    onSearch: () -> Unit,
    onUsb: () -> Unit,
) {
    val usb by viewModel.usb.collectAsState()
    val address by viewModel.address.collectAsState()
    val connecting = engine.link == Link.CONNECTING || engine.link == Link.RECONNECTING
    OutlinedTextField(
        value = address,
        onValueChange = viewModel::setAddress,
        modifier = Modifier.fillMaxWidth(),
        enabled = !connecting,
        label = { Text(stringResource(R.string.wifi_address)) },
        supportingText = { Text(stringResource(R.string.wifi_address_hint)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onConnect() }),
    )
    if (connecting) {
        WideTonalButton(R.string.cancel, viewModel::disconnect)
    } else {
        WideButton(R.string.connect, onConnect, enabled = Pm3Client.isAddress(address))
        WideTonalButton(R.string.bluetooth_search, onSearch)
        if (usb) WideButton(R.string.connect_usb, onUsb, enabled = true)
    }
}

/** One plain command line until the terminal screen exists (WP13). */
@Composable
private fun CommandControls(viewModel: ConnectViewModel, engine: EngineState) {
    val command by viewModel.command.collectAsState()
    var settingPasskey by rememberSaveable { mutableStateOf(false) }
    if (settingPasskey) {
        PasskeyForm(onCancel = { settingPasskey = false }) {
            settingPasskey = false
            viewModel.requirePairing(it)
        }
        return
    }
    OutlinedTextField(
        value = command,
        onValueChange = viewModel::setCommand,
        modifier = Modifier.fillMaxWidth(),
        enabled = !engine.running,
        label = { Text(stringResource(R.string.command)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Go,
        ),
        keyboardActions = KeyboardActions(onGo = { viewModel.run() }),
    )
    if (engine.running) {
        Button(
            onClick = viewModel::stop,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError),
        ) { Text(stringResource(if (engine.stopping) R.string.force_stop else R.string.stop)) }
    } else {
        WideButton(R.string.run, viewModel::run, enabled = command.isNotBlank())
    }
    if (!engine.running && EngineService.bluetoothAddress(engine.address) != null) {
        val open = remember(engine.address) { viewModel.isOpenToAll() }
        if (open) Text(stringResource(R.string.pairing_open), color = MaterialTheme.colorScheme.error)
        WideTonalButton(R.string.pairing_set, { settingPasskey = true })
    }
    WideTonalButton(R.string.disconnect, viewModel::disconnect)
}

/** The module ships without protection: anyone in range can connect and run commands. */
@Composable
private fun PasskeyForm(onCancel: () -> Unit, onPasskey: (String) -> Unit) {
    // Not saveable: Android would write it to storage.
    var passkey by remember { mutableStateOf("") }
    val done = { if (ConnectViewModel.isPasskey(passkey)) onPasskey(passkey) }
    Text(stringResource(R.string.pairing_explanation))
    OutlinedTextField(
        value = passkey,
        onValueChange = { passkey = it.filter { c -> c in '0'..'9' }.take(6) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.passkey)) },
        supportingText = { Text(stringResource(R.string.passkey_hint)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { done() }),
    )
    WideButton(R.string.pairing_require, done, enabled = ConnectViewModel.isPasskey(passkey))
    WideTonalButton(R.string.cancel, onCancel)
}

@Composable
private fun Found(proxmarks: List<FoundProxmark>, modifier: Modifier, onChoose: (FoundProxmark) -> Unit) {
    LazyColumn(modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(proxmarks, key = { it.address }) { proxmark ->
            Button({ onChoose(proxmark) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(proxmark.name.ifEmpty { proxmark.address })
            }
        }
    }
}

@Composable
private fun Output(lines: List<String>, modifier: Modifier) {
    val list = rememberLazyListState()
    // Also for lines that arrive together with the end of the command: they hold the result.
    LaunchedEffect(lines) {
        if (lines.isNotEmpty()) list.scrollToItem(lines.lastIndex)
    }
    LazyColumn(modifier, list) {
        items(lines) { line ->
            Text(line, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun WideButton(@StringRes text: Int, onClick: () -> Unit, enabled: Boolean) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled) { Text(stringResource(text)) }

@Composable
private fun WideTonalButton(@StringRes text: Int, onClick: () -> Unit) =
    FilledTonalButton(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(text)) }
