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
import io.github.muelli.feldmark.MainActivity
import io.github.muelli.feldmark.R
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.pm3.Execution
import io.github.muelli.feldmark.pm3.Pm3Client
import java.io.File
import java.util.concurrent.ConcurrentSkipListMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Runs the native client in the `:engine` process. If the client crashes, only this process ends.
 * In the foreground while a Proxmark is connected, so that long commands go on with the screen off.
 */
class EngineService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val client by lazy { Pm3Client.get(File(noBackupFilesDir, "client")) }
    private val pending = ConcurrentSkipListMap<Long, Execution>()
    private val listeners = CopyOnWriteArrayList<IEngineListener>()
    @Volatile private var address: String? = null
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
            start(id, client.connect(address, line(id))) { connected ->
                if (connected) {
                    this@EngineService.address = address
                    main.post { startForeground(address) }
                }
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

    private fun end(reason: String) {
        if (ending) return
        ending = true
        Log.info(TAG) { "end: $reason" }
        tell { it.onShutdown() }
        pending.values.forEach { it.abort() }
        val exit = Runnable {
            Log.info(TAG) { "process ends" }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            // The client keeps global state. The next connection starts with a new process.
            Process.killProcess(Process.myPid())
        }
        client.close().whenComplete { _, _ -> main.post(exit) }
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
            .setContentTitle(if (address == null) getString(R.string.connecting) else getString(R.string.connected_to, address))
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
        private const val IDLE_MS = 10 * 60_000L
        private val IDLE = Any()

        fun intent(context: Context) = Intent(context, EngineService::class.java)
    }
}
