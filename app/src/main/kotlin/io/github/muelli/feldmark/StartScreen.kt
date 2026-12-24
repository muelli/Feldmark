// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FabPosition
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeExtendedFloatingActionButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.muelli.feldmark.engine.EngineState
import io.github.muelli.feldmark.engine.Link
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.parser.FirmwareMatch
import io.github.muelli.feldmark.pm3.Pm3Client
import io.github.muelli.feldmark.transport.FoundProxmark

private enum class Tab(@StringRes val label: Int, @DrawableRes val icon: Int) {
    SCAN(R.string.tab_scan, R.drawable.ic_symbol_contactless),
    SNIFF(R.string.tab_sniff, R.drawable.ic_symbol_hearing),
    LIBRARY(R.string.tab_library, R.drawable.ic_symbol_folder_open),
    TERMINAL(R.string.tab_terminal, R.drawable.ic_symbol_terminal),
    DEVICE(R.string.tab_device, R.drawable.ic_symbol_settings),
}

/**
 * [onConnect] is called before a connection starts. [onSearch] looks for Proxmarks in Bluetooth range.
 * [onUsb] connects to the one on the USB port. [appSettings] are the switches of the app itself.
 * [shortcut] is what the user tapped on the app icon, until [onShortcut].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StartScreen(
    viewModel: ConnectViewModel,
    identifyViewModel: IdentifyViewModel,
    libraryViewModel: LibraryViewModel,
    sniffViewModel: SniffViewModel,
    terminalViewModel: TerminalViewModel,
    deviceViewModel: DeviceViewModel,
    onOpenLog: () -> Unit,
    onOpenEngagement: () -> Unit = {},
    onConnect: () -> Unit = {},
    onSearch: () -> Unit = {},
    onUsb: () -> Unit = {},
    appSettings: @Composable () -> Unit = {},
    shortcut: Shortcut? = null,
    onShortcut: () -> Unit = {},
) {
    val found by viewModel.found.collectAsState()
    val engine by viewModel.engine.collectAsState()
    val connect = {
        onConnect()
        viewModel.connect()
    }
    var tab by rememberSaveable { mutableStateOf(Tab.SCAN) }
    var form by rememberSaveable { mutableStateOf<DeviceForm?>(null) }
    LaunchedEffect(tab) { Log.trace("Navigation") { "tab $tab" } }
    LaunchedEffect(form) { Log.trace("Navigation") { "form $form" } }
    LaunchedEffect(shortcut) {
        if (shortcut != null) Log.trace("Navigation") { "shortcut $shortcut" }
        when (shortcut) {
            null -> return@LaunchedEffect
            Shortcut.IDENTIFY -> {
                libraryViewModel.close()
                tab = Tab.SCAN
                if (engine.link == Link.CONNECTED && !engine.running) identifyViewModel.identify()
            }
            Shortcut.READER, Shortcut.NEWEST_CARD -> {
                // Without such a card, the library says how to get one.
                tab = Tab.LIBRARY
                if (shortcut == Shortcut.READER) libraryViewModel.openNewest(Shortcut.READER_FAMILIES) else libraryViewModel.openNewest()
            }
        }
        onShortcut()
    }
    val library by libraryViewModel.state.collectAsState()
    if (library.open != null) {
        CardScreen(libraryViewModel, engine, viewModel::stop)
        return
    }
    val searching = found != null
    val inLibrary = !searching && tab == Tab.LIBRARY
    val connected = !searching && engine.link == Link.CONNECTED
    val identifying = connected && tab == Tab.SCAN
    val sniffing = connected && tab == Tab.SNIFF
    val inTerminal = connected && tab == Tab.TERMINAL
    val inDevice = !searching && tab == Tab.DEVICE
    val device by deviceViewModel.state.collectAsState()
    val identified by identifyViewModel.state.collectAsState()
    FeelChange(identified) { before, now -> feel(before, now) }
    if (inTerminal) FeelChange(engine) { before, now -> feel(before, now) }
    val terminal by terminalViewModel.state.collectAsState()
    // The keyboard leaves little room.
    val typing = (inTerminal || inDevice) && WindowInsets.isImeVisible
    val sniff by sniffViewModel.state.collectAsState()
    FeelChange(sniff) { before, now -> feel(before, now) }
    val snackbar = remember { SnackbarHostState() }
    SniffMessages(sniffViewModel, sniff, snackbar)
    DeviceMessages(deviceViewModel, device, snackbar)
    LibraryMessages(libraryViewModel, library, snackbar)
    val wide = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= WIDE
    // In both, the insets of the edges that they touch are their own.
    Row {
        if (wide && !searching) Rail(tab) { tab = it }
        Scaffold(
            modifier = Modifier.weight(1f),
            snackbarHost = { SnackbarHost(snackbar) },
            floatingActionButtonPosition = FabPosition.Center,
            floatingActionButton = {
                if (identifying && !engine.running) {
                    LargeExtendedFloatingActionButton(tap(R.string.identify, identifyViewModel::identify)) {
                        Icon(painterResource(R.drawable.ic_symbol_contactless), contentDescription = null)
                        Spacer(Modifier.width(16.dp))
                        Text(stringResource(R.string.identify))
                    }
                }
            },
            bottomBar = {
                Column(Modifier.imePadding()) {
                    Column(
                        modifier = (if (searching) Modifier.navigationBarsPadding() else Modifier).padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        when {
                            searching -> WideTonalButton(R.string.cancel, viewModel::endSearch)
                            inLibrary -> {
                                WideTonalButton(R.string.engagement_title, onOpenEngagement)
                                ImportDictionaryButton(libraryViewModel)
                            }
                            sniffing -> SniffControls(sniffViewModel, sniff, engine, viewModel::stop)
                            identifying -> if (engine.running) StopButton(engine, viewModel::stop)
                            inTerminal -> TerminalControls(terminalViewModel, terminal, engine, viewModel::stop)
                            inDevice && connected -> when (val open = form) {
                                null -> {
                                    if (engine.running) StopButton(engine, viewModel::stop)
                                    WideTonalButton(R.string.disconnect, viewModel::disconnect)
                                }
                                else -> DeviceFormFields(open, deviceViewModel, device, !engine.running) { form = null }
                            }
                            else -> ConnectControls(viewModel, engine, connect, onSearch, onUsb)
                        }
                        if (!connected && !inLibrary && !inDevice) WideTonalButton(R.string.open_log, onOpenLog)
                    }
                    if (!searching && !typing && !wide) Tabs(tab) { tab = it }
                }
            },
        ) { insets ->
            Column(Modifier.fillMaxSize().padding(insets).padding(horizontal = 16.dp)) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall)
                Text(if (searching) stringResource(R.string.bluetooth_searching) else statusText(engine), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyLarge)
                if (searching || engine.running || engine.link == Link.CONNECTING || engine.link == Link.RECONNECTING) {
                    LinearWavyProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                }
                val list = found
                when {
                    list != null -> Found(list, Modifier.fillMaxWidth().weight(1f)) {
                        onConnect()
                        viewModel.connect(it)
                    }
                    inLibrary -> Library(libraryViewModel, library, Modifier.fillMaxWidth().weight(1f))
                    sniffing -> Sniff(sniffViewModel, sniff, !engine.running && !sniff.running, Modifier.fillMaxWidth().weight(1f), libraryViewModel::save)
                    identifying -> {
                        if (remember(engine.address, engine.running) { viewModel.isOpenToAll() }) {
                            Text(stringResource(R.string.pairing_open), color = MaterialTheme.colorScheme.error)
                            SmallButton(R.string.pairing_set) {
                                form = DeviceForm.PASSKEY
                                tab = Tab.DEVICE
                            }
                        }
                        BatteryWarning(engine)
                        if (engine.firmware == FirmwareMatch.OLDER) Text(stringResource(R.string.firmware_older))
                        IdentifyResults(
                            identified,
                            enabled = !engine.running,
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            isSaved = { libraryViewModel.saved(it, library.cards) != null },
                            onSave = libraryViewModel::save,
                        ) { command ->
                            terminalViewModel.run(command)
                            tab = Tab.TERMINAL
                        }
                    }
                    inTerminal && terminal.browsing -> History(terminalViewModel, terminal, Modifier.fillMaxWidth().weight(1f))
                    inDevice -> Device(deviceViewModel, device, engine, Modifier.fillMaxWidth().weight(1f), { form = it }) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            appSettings()
                            WideTonalButton(R.string.open_log, onOpenLog)
                        }
                    }
                    // Also without a connection: the last output often says why.
                    else -> Console(engine, Modifier.fillMaxWidth().weight(1f))
                }
            }
        }
    }
}

/** From this width on, Android recommends a rail. */
private val WIDE = 600.dp

@Composable
private fun Rail(selected: Tab, onSelect: (Tab) -> Unit) = NavigationRail {
    // Near the thumb.
    Spacer(Modifier.weight(1f))
    for (tab in Tab.entries) {
        NavigationRailItem(
            selected = tab == selected,
            onClick = { onSelect(tab) },
            icon = { Icon(painterResource(tab.icon), contentDescription = null) },
            label = { TabLabel(tab) },
        )
    }
    Spacer(Modifier.height(8.dp))
}

/** Five of them share the width, so their text grows only a little with the system's. */
@Composable
private fun TabLabel(tab: Tab) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.15f))) {
        Text(stringResource(tab.label), maxLines = 1)
    }
}

@Composable
private fun Tabs(selected: Tab, onSelect: (Tab) -> Unit) = NavigationBar {
    for (tab in Tab.entries) {
        NavigationBarItem(
            selected = tab == selected,
            onClick = { onSelect(tab) },
            icon = { Icon(painterResource(tab.icon), contentDescription = null) },
            label = { TabLabel(tab) },
        )
    }
}

@Composable
fun StopButton(engine: EngineState, onStop: () -> Unit) {
    val label = if (engine.stopping) R.string.force_stop else R.string.stop
    Button(
        onClick = tap(label, onStop),
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError),
    ) { Text(stringResource(label)) }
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

@Composable
private fun Found(proxmarks: List<FoundProxmark>, modifier: Modifier, onChoose: (FoundProxmark) -> Unit) {
    LazyColumn(modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(proxmarks, key = { it.address }) { proxmark ->
            Button(tap(R.string.connect) { onChoose(proxmark) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(proxmark.name.ifEmpty { proxmark.address })
            }
        }
    }
}

@Composable
fun WideButton(@StringRes text: Int, onClick: () -> Unit, enabled: Boolean) =
    Button(tap(text, onClick), Modifier.fillMaxWidth().heightIn(min = 56.dp).traceIgnored(text, enabled), enabled) { ButtonText(text) }

@Composable
fun WideTonalButton(@StringRes text: Int, onClick: () -> Unit, enabled: Boolean = true) =
    FilledTonalButton(tap(text, onClick), Modifier.fillMaxWidth().heightIn(min = 56.dp).traceIgnored(text, enabled), enabled = enabled) { ButtonText(text) }

/** In the middle even with two lines, as with large text. */
@Composable
private fun ButtonText(@StringRes text: Int) = Text(stringResource(text), textAlign = TextAlign.Center)
