// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.RemoteException
import io.github.muelli.feldmark.ClientDictionaries
import io.github.muelli.feldmark.MainActivity
import io.github.muelli.feldmark.R
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.pm3.Execution
import io.github.muelli.feldmark.pm3.Pm3Client
import io.github.muelli.feldmark.transport.AndroidGatt
import io.github.muelli.feldmark.transport.BleLink
import io.github.muelli.feldmark.transport.PairingException
import io.github.muelli.feldmark.transport.ProxmarkLink
import io.github.muelli.feldmark.transport.SocketBridge
import io.github.muelli.feldmark.transport.UsbProxmark
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentSkipListMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Runs the native client in the `:engine` process. If the client crashes, only this process ends.
 * In the foreground while a Proxmark is connected, so that long commands go on with the screen off.
 */
class EngineService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val client by lazy {
        val home = clientHome
        try {
            ClientDictionaries(this).install(home)
        } catch (e: IOException) {
            Log.error(TAG, e) { "the client has no dictionaries and data files" }
        }
        Pm3Client.get(home)
    }
    private val pending = ConcurrentSkipListMap<Long, Execution>()
    private val listeners = CopyOnWriteArrayList<IEngineListener>()
    @Volatile private var address: String? = null
    @Volatile private var bridge: SocketBridge? = null
    private var ending = false

    private val binder = object : IEngine.Stub() {
        override fun pid() = Process.myPid()
        override fun address() = this@EngineService.address
        override fun pending() = pending.lastEntry()?.key ?: 0L
        override fun addListener(listener: IEngineListener) {
            listeners += listener
        }

        override fun connect(id: Long, address: String) {
            Log.info(TAG) { "command $id: connect to $address" }
            val bluetooth = bluetoothAddress(address)
            when {
                bluetooth != null -> openLink(id, address) { BleLink.open { AndroidGatt(this@EngineService, bluetooth) } }
                address == USB -> openLink(id, address) { UsbProxmark(this@EngineService).open() }
                else -> start(id, client.connect(address, line(id))) { if (it) connected(address) }
            }
        }

        override fun execute(id: Long, command: String) {
            Log.info(TAG) { "command $id" }
            start(id, client.execute(command, line(id))) {}
        }

        override fun abort(id: Long) {
            Log.info(TAG) { "stop command $id" }
            pending[id]?.abort()
        }

        override fun shutdown() {
            main.post { end("requested") }
        }
    }

    private fun connected(address: String) {
        this.address = address
        main.post {
            startForeground(address)
            watch()
        }
    }

    /** Notices a loss while no command runs. A running command notices by itself. */
    private fun watch() {
        main.removeCallbacksAndMessages(WATCH)
        main.postDelayed({
            if (!pending.isEmpty()) return@postDelayed watch()
            client.check().whenComplete { result, _ ->
                main.post { if (pending.isEmpty() && result?.connected != true) end("connection lost", lost = true) else watch() }
            }
        }, WATCH, WATCH_MS)
    }

    /** For links that the client cannot open itself. With Android's pairing dialog this can take minutes. */
    private fun openLink(id: Long, address: String, open: () -> ProxmarkLink) = thread(name = "link-open") {
        try {
            val link = open()
            val bridge = SocketBridge(link) { main.post(::linkClosed) }
            this.bridge = bridge
            start(id, client.connectSocket(bridge.name, line(id))) { if (it) connected(address) }
        } catch (e: Exception) {
            // Also a missing permission, or an address that is none.
            Log.error(TAG, e) { "no link to $address" }
            tell { it.onFinished(id, if (e is PairingException) IEngineListener.NOT_PAIRED else -1, false) }
            main.post { end("no link") }
        }
    }

    /** A running command notices by itself, and its end reports the loss. */
    private fun linkClosed() {
        if (pending.isEmpty()) end("connection lost", lost = true)
    }

    override fun onBind(intent: Intent): IBinder {
        Log.debug(TAG) { "bound" }
        return binder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.debug(TAG) { "start: ${intent?.action}" }
        startForeground(address)
        if (intent?.action == ACTION_DISCONNECT) end("notification")
        return START_NOT_STICKY
    }

    private fun line(id: Long): (String) -> Unit = { line -> tell { it.onLine(id, line) } }

    private fun start(id: Long, execution: Execution, onDone: (connected: Boolean) -> Unit) {
        pending[id] = execution
        execution.whenComplete { result, error ->
            pending.remove(id)
            val connected = result?.connected ?: false
            onDone(connected)
            // -1 is the client's code for an undefined error.
            tell { it.onFinished(id, if (error == null) result.code else -1, connected) }
            main.post { if (startedForProxmark && !connected) end("no Proxmark") else waitForIdle() }
        }
    }

    // Commands that need no Proxmark can also run while the service is only bound.
    private val startedForProxmark get() = address != null || inForeground

    private fun tell(what: (IEngineListener) -> Unit) {
        for (listener in listeners) {
            try {
                what(listener)
            } catch (e: RemoteException) {
                Log.debug(TAG) { "a UI is gone: $e" }
                listeners -= listener
            }
        }
    }

    private fun waitForIdle() {
        main.removeCallbacksAndMessages(IDLE)
        main.postDelayed({
            val charging = getSystemService(BatteryManager::class.java).isCharging
            if (pending.isEmpty() && !charging) end("idle on battery") else waitForIdle()
        }, IDLE, IDLE_MS)
    }

    private fun end(reason: String, lost: Boolean = false) {
        if (ending) return
        ending = true
        Log.info(TAG) { "end: $reason" }
        tell { it.onShutdown(lost) }
        pending.values.forEach { it.abort() }
        val exit = Runnable {
            Log.info(TAG) { "process ends" }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            // The client keeps global state. The next connection starts with a new process.
            Process.killProcess(Process.myPid())
        }
        client.close().whenComplete { _, _ ->
            // The client's goodbye may still be on its way.
            bridge?.drain(DRAIN_MS)
            main.post(exit)
        }
        // For a command that does not react to the stop.
        main.postDelayed(exit, CLOSE_MS)
    }

    private var inForeground = false

    // Also while ending: Android insists on it after every start.
    private fun startForeground(address: String?) {
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val disconnect = PendingIntent.getService(
            this, 0, Intent(this, EngineService::class.java).setAction(ACTION_DISCONNECT), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(when {
                address == null -> getString(R.string.connecting)
                address == USB -> getString(R.string.connected_usb)
                bluetoothAddress(address) != null -> getString(R.string.connected_bluetooth)
                else -> getString(R.string.connected_to, address)
            })
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, getString(R.string.disconnect), disconnect).build())
            .setOngoing(true)
            .build()
        startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        inForeground = true
    }

    override fun onDestroy() {
        Log.debug(TAG) { "destroyed" }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "Engine"
        private const val CHANNEL = "connection"
        private const val NOTIFICATION = 1
        private const val ACTION_DISCONNECT = "disconnect"
        private const val CLOSE_MS = 5_000L
        private const val DRAIN_MS = 1_000L
        private const val IDLE_MS = 10 * 60_000L
        private val IDLE = Any()
        private const val WATCH_MS = 2_000L
        private val WATCH = Any()

        private const val BLUETOOTH = "ble:"

        /** The address of the Proxmark on the USB port, for [IEngine.connect]. No host name has a colon. */
        const val USB = "usb:"

        /** The form in which [IEngine.connect] takes a Bluetooth address. */
        fun bluetooth(address: String) = BLUETOOTH + address

        /** The Bluetooth address in [address], or null if it is a network address. */
        fun bluetoothAddress(address: String?): String? =
            if (address != null && address.startsWith(BLUETOOTH)) address.removePrefix(BLUETOOTH) else null

        /** The client keeps its settings here, and writes its files here. The UI process fetches them. */
        val Context.clientHome get() = File(noBackupFilesDir, "client")

        fun intent(context: Context) = Intent(context, EngineService::class.java)
    }
}
