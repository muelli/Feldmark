// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.muelli.feldmark.engine.EngineService
import io.github.muelli.feldmark.engine.EngineState
import io.github.muelli.feldmark.engine.Link
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.parser.BluetoothSettings
import io.github.muelli.feldmark.parser.DeviceOutput
import io.github.muelli.feldmark.parser.FirmwareMatch
import io.github.muelli.feldmark.parser.WifiLink
import io.github.muelli.feldmark.parser.WifiSettings
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

enum class DeviceForm { PASSKEY, NAME, WIFI }

private val TIME = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault())
private val IDLE_CHOICES = listOf(0, 300, 900, 3600)

/** [appSettings] is what follows the settings of the Proxmark, and is there without a connection as well. */
@Composable
fun Device(
    viewModel: DeviceViewModel,
    state: DeviceState,
    engine: EngineState,
    modifier: Modifier,
    onForm: (DeviceForm) -> Unit,
    appSettings: @Composable () -> Unit,
) {
    var forgetting by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    val connected = engine.link == Link.CONNECTED
    val enabled = connected && !engine.running
    LaunchedEffect(enabled) { if (enabled) viewModel.load() }
    if (forgetting) Question(stringResource(R.string.paired_forget_question), R.string.paired_forget_confirm, { forgetting = false }, viewModel::forgetPaired)
    if (leaving) Question(stringResource(R.string.wifi_off_question), R.string.wifi_off, { leaving = false }, viewModel::leaveWifi)
    LazyColumn(modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (connected) {
            item { SectionTitle(stringResource(R.string.device_proxmark)) }
            item { Labelled(R.string.device_battery, known(state.battery)) }
            item { Labelled(R.string.device_firmware, known(state.firmware)) }
            when (engine.firmware) {
                FirmwareMatch.OLDER -> item { Text(stringResource(R.string.firmware_older)) }
                FirmwareMatch.DIFFERENT -> item { Text(stringResource(R.string.firmware_different)) }
                FirmwareMatch.SAME, null -> Unit
            }
            item { Labelled(R.string.device_module, known(state.module)) }
            if (state.readAt != null) item { Text(stringResource(R.string.device_read_at, TIME.format(state.readAt))) }
            item { WideTonalButton(R.string.device_refresh, viewModel::refresh, enabled) }
            item { SectionTitle(stringResource(R.string.device_bluetooth)) }
            bluetooth(state.bluetooth, enabled, onForm) { forgetting = true }
            item { SectionTitle(stringResource(R.string.device_wifi)) }
            item { Text(text(state.wifi)) }
            item { WideTonalButton(R.string.wifi_choose, { onForm(DeviceForm.WIFI) }, enabled) }
            if (state.wifi != null && state.wifi.link != WifiLink.OFF) {
                item { WideTonalButton(R.string.wifi_off, { if (isWifi(engine.address)) leaving = true else viewModel.leaveWifi() }, enabled) }
            }
            item { SectionTitle(stringResource(R.string.device_idle)) }
            item { Idle(state.idle, enabled, viewModel::setIdle) }
        }
        item { SectionTitle(stringResource(R.string.app_name)) }
        item { appSettings() }
    }
}

private fun isWifi(address: String?) = address != EngineService.USB && EngineService.bluetoothAddress(address) == null

@Composable
private fun known(value: String?) = value ?: stringResource(R.string.device_unknown)

private fun LazyListScope.bluetooth(
    settings: BluetoothSettings?,
    enabled: Boolean,
    onForm: (DeviceForm) -> Unit,
    onForget: () -> Unit,
) {
    item { Labelled(R.string.device_name, known(settings?.name)) }
    item { WideTonalButton(R.string.name_change, { onForm(DeviceForm.NAME) }, enabled) }
    item {
        val open = settings?.on == true && (settings.pairing == false || settings.factoryPasskey)
        Text(
            stringResource(
                when {
                    settings == null -> R.string.device_unknown
                    !settings.on -> R.string.bluetooth_off
                    settings.pairing == null -> R.string.device_unknown
                    settings.pairing == false -> R.string.pairing_open
                    settings.factoryPasskey -> R.string.pairing_factory
                    else -> R.string.pairing_required
                },
            ),
            color = if (open) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
    item { WideTonalButton(R.string.pairing_set, { onForm(DeviceForm.PASSKEY) }, enabled) }
    val paired = settings?.paired ?: 0
    if (paired > 0) {
        item { Labelled(R.string.paired_devices, paired.toString()) }
        item { WideTonalButton(R.string.paired_forget, onForget, enabled) }
    }
}

@Composable
private fun text(wifi: WifiSettings?): String = when (wifi?.link) {
    null -> stringResource(R.string.device_unknown)
    WifiLink.OFF -> stringResource(R.string.wifi_is_off)
    WifiLink.NOT_CONNECTED -> stringResource(R.string.wifi_not_connected)
    WifiLink.CONNECTING -> stringResource(R.string.connecting)
    WifiLink.NO_ADDRESS -> stringResource(R.string.wifi_no_address)
    WifiLink.CONNECTED -> stringResource(R.string.wifi_connected, wifi.address.orEmpty())
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Idle(seconds: Int?, enabled: Boolean, onChoose: (Int) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    // Another client may have set any time.
    for (choice in (IDLE_CHOICES + listOfNotNull(seconds)).distinct().sorted()) {
        FilterChip(
            selected = choice == seconds,
            onClick = tap(R.string.device_idle) { onChoose(choice) },
            enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp).traceIgnored(R.string.device_idle, enabled),
            label = {
                Text(
                    when {
                        choice == 0 -> stringResource(R.string.idle_never)
                        choice % 60 == 0 -> stringResource(R.string.idle_minutes, choice / 60)
                        else -> stringResource(R.string.idle_seconds, choice)
                    },
                )
            },
        )
    }
}

/** What the bottom of the screen shows instead of its buttons. */
@Composable
fun DeviceFormFields(form: DeviceForm, viewModel: DeviceViewModel, state: DeviceState, enabled: Boolean, onClose: () -> Unit) = when (form) {
    DeviceForm.PASSKEY -> PasskeyForm(enabled, onClose) {
        onClose()
        viewModel.requirePairing(it)
    }
    DeviceForm.NAME -> NameForm(state.bluetooth?.name.orEmpty(), enabled, onClose) {
        onClose()
        viewModel.rename(it)
    }
    DeviceForm.WIFI -> WifiForm(enabled, onClose) { ssid, password ->
        onClose()
        viewModel.joinWifi(ssid, password)
    }
}

/** The module ships without protection: anyone in range can connect and run commands. */
@Composable
private fun PasskeyForm(enabled: Boolean, onCancel: () -> Unit, onPasskey: (String) -> Unit) {
    // Not saveable: Android would write it to storage.
    var passkey by remember { mutableStateOf("") }
    val valid = enabled && ConnectViewModel.isPasskey(passkey)
    val done = { if (valid) onPasskey(passkey) }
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
    WideButton(R.string.pairing_require, done, valid)
    WideTonalButton(R.string.cancel, onCancel)
}

@Composable
private fun NameForm(current: String, enabled: Boolean, onCancel: () -> Unit, onName: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(current) }
    val valid = enabled && DeviceOutput.setName(name) != null
    val done = { if (valid) onName(name) }
    Text(stringResource(R.string.name_explanation))
    OutlinedTextField(
        value = name,
        onValueChange = { name = it.take(DeviceOutput.MAX_NAME) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.name_new)) },
        supportingText = { Text(stringResource(R.string.name_hint)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { done() }),
    )
    WideButton(R.string.name_set, done, valid)
    WideTonalButton(R.string.cancel, onCancel)
}

@Composable
private fun WifiForm(enabled: Boolean, onCancel: () -> Unit, onJoin: (String, String) -> Unit) {
    var ssid by rememberSaveable { mutableStateOf("") }
    // Not saveable: Android would write it to storage.
    var password by remember { mutableStateOf("") }
    val valid = enabled && DeviceOutput.joinWifi(ssid, password) != null
    val done = { if (valid) onJoin(ssid, password) }
    Text(stringResource(R.string.wifi_explanation))
    OutlinedTextField(
        value = ssid,
        onValueChange = { ssid = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.wifi_name)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
    )
    OutlinedTextField(
        value = password,
        onValueChange = { password = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.wifi_password)) },
        supportingText = { Text(stringResource(R.string.wifi_password_hint)) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { done() }),
    )
    WideButton(R.string.wifi_join, done, valid)
    WideTonalButton(R.string.cancel, onCancel)
}

@Composable
fun DeviceMessages(viewModel: DeviceViewModel, state: DeviceState, snackbar: SnackbarHostState) {
    val message = state.message ?: return
    val text = stringResource(label(message))
    LaunchedEffect(message) {
        snackbar.showSnackbar(text)
        viewModel.messageShown()
    }
}

@StringRes
private fun label(message: DeviceMessage): Int = when (message) {
    DeviceMessage.SAVED -> R.string.device_saved
    DeviceMessage.FAILED -> R.string.device_failed
    DeviceMessage.NO_ADDRESS -> R.string.wifi_no_address
    DeviceMessage.RESTARTS -> R.string.device_restarts
}

@Composable
fun SwitchRow(@StringRes label: Int, on: Boolean, onChange: (Boolean) -> Unit) {
    val text = stringResource(label)
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Switch) {
            Log.trace("Tap") { "$text: $it" }
            onChange(it)
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = null)
    }
}
