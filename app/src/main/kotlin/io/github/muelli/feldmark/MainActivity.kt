// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.muelli.feldmark.engine.EngineService.Companion.clientHome
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.transport.BleScanner
import io.github.muelli.feldmark.transport.UsbProxmark
import java.io.Closeable

private val BLUETOOTH = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

private enum class Screen { START, LOG, ENGAGEMENT }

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
                    BleScanner(applicationContext),
                    ::isPaired,
                )
            }
        }
    }

    private val identifyViewModel: IdentifyViewModel by viewModels {
        viewModelFactory { initializer { (application as FeldmarkApplication).let { IdentifyViewModel(it.engine.session, it.journal) } } }
    }

    private val sniffViewModel: SniffViewModel by viewModels {
        viewModelFactory {
            initializer {
                val app = application as FeldmarkApplication
                SniffViewModel(app.engine.session, app.journal, AndroidUserFiles(app.contentResolver), app.clientHome, app.io)
            }
        }
    }

    private val terminalViewModel: TerminalViewModel by viewModels {
        viewModelFactory {
            initializer {
                val app = application as FeldmarkApplication
                TerminalViewModel(app.engine.session, app.history, app.snippets, app.io)
            }
        }
    }

    private val deviceViewModel: DeviceViewModel by viewModels {
        viewModelFactory {
            initializer {
                val app = application as FeldmarkApplication
                DeviceViewModel(app.engine.session, app.io, connectViewModel::setAddress)
            }
        }
    }

    private val engagementViewModel: EngagementViewModel by viewModels {
        viewModelFactory {
            initializer {
                val app = application as FeldmarkApplication
                EngagementViewModel(app.engagement, AndroidUserFiles(app.contentResolver), app.io)
            }
        }
    }

    private val libraryViewModel: LibraryViewModel by viewModels {
        viewModelFactory {
            initializer {
                val app = application as FeldmarkApplication
                LibraryViewModel(
                    app.cards,
                    app.dictionaries,
                    AndroidUserFiles(app.contentResolver),
                    app.work,
                    ClientDictionaries(app)::list,
                    app.io,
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

    private val bluetoothPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        Log.debug("Permission") { "Bluetooth: $granted" }
        if (granted.values.all { it }) search()
    }

    private val turnOnBluetooth = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        Log.debug("Permission") { "turn on Bluetooth: ${result.resultCode}" }
        if (result.resultCode == RESULT_OK) search()
    }

    private fun search() {
        val missing = BLUETOOTH.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        when {
            missing.isNotEmpty() -> bluetoothPermission.launch(BLUETOOTH)
            connectViewModel.search() -> Unit
            getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == false ->
                turnOnBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        }
    }

    @SuppressLint("MissingPermission")
    private fun isPaired(address: String): Boolean =
        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
            getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(address).bondState == BluetoothDevice.BOND_BONDED

    private val appearance by lazy { Appearance(getSharedPreferences("appearance", MODE_PRIVATE)) }
    private var shortcut by mutableStateOf<Shortcut?>(null)

    private val usb by lazy { UsbProxmark(applicationContext) }
    private var usbWatch: Closeable? = null

    private fun connectUsb() = usb.askForPermission { granted ->
        if (granted) {
            askForNotifications()
            connectViewModel.connectUsb()
        }
    }

    /** The user chose Feldmark when Android asked what to open for the Proxmark. */
    private fun connectIfPluggedIn(intent: Intent) {
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED && usb.attached) connectUsb()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        connectIfPluggedIn(intent)
        shortcut = Shortcut.of(intent)
    }

    override fun onStart() {
        super.onStart()
        usbWatch = usb.watch(connectViewModel::setUsb)
    }

    override fun onStop() {
        super.onStop()
        usbWatch?.close()
        connectViewModel.endSearch()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            FeldmarkTheme(dynamicColor = appearance.wallpaperColours) { Screens() }
        }
        if (savedInstanceState == null) {
            connectIfPluggedIn(intent)
            shortcut = Shortcut.of(intent)
        }
    }

    @Composable
    private fun Screens() {
        var screen by rememberSaveable { mutableStateOf(Screen.START) }
        // Keeps the tab while another screen is open.
        val states = rememberSaveableStateHolder()
        LaunchedEffect(shortcut) { if (shortcut != null) screen = Screen.START }
        LaunchedEffect(screen) { Log.trace("Navigation") { "show $screen" } }
        BackHandler(enabled = screen != Screen.START) { screen = Screen.START }
        when (screen) {
            Screen.START -> states.SaveableStateProvider(Screen.START) {
                StartScreen(
                    connectViewModel,
                    identifyViewModel,
                    libraryViewModel,
                    sniffViewModel,
                    terminalViewModel,
                    deviceViewModel,
                    onOpenLog = { screen = Screen.LOG },
                    onOpenEngagement = { screen = Screen.ENGAGEMENT },
                    onConnect = ::askForNotifications,
                    onSearch = ::search,
                    onUsb = ::connectUsb,
                    appSettings = {
                        val log by logViewModel.state.collectAsState()
                        SwitchRow(R.string.wallpaper_colours, appearance.wallpaperColours) { appearance.wallpaperColours = it }
                        SwitchRow(R.string.log_record_trace, log.recordsTrace, logViewModel::recordTrace)
                    },
                    shortcut = shortcut,
                    onShortcut = { shortcut = null },
                )
            }
            Screen.LOG -> LogScreen(logViewModel, onBack = { screen = Screen.START })
            Screen.ENGAGEMENT -> EngagementScreen(engagementViewModel, onBack = { screen = Screen.START })
        }
    }
}
