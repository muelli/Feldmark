// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.engine

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Process
import io.github.muelli.feldmark.log.Log

/** Binds the UI process to [EngineService]. */
class EngineConnection(private val context: Context) : EngineSession.Host {
    val session = EngineSession(this)
    private var bound = false
    private var attached = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            // Robolectric has no service and gives null twice.
            val engine = IEngine.Stub.asInterface(service) ?: return
            attached = true
            session.attach(engine)
        }

        override fun onServiceDisconnected(name: ComponentName) = gone()
        override fun onBindingDied(name: ComponentName) = gone()
    }

    /** Finds an engine that outlived the UI process. Starts none. */
    fun find() = bind(0)

    override fun start(): Boolean = try {
        context.startForegroundService(EngineService.intent(context))
        if (!attached) bind(Context.BIND_AUTO_CREATE)
        true
    } catch (e: IllegalStateException) {
        // Android allows this only while the app is visible.
        Log.warn(TAG) { "the engine may not start: $e" }
        false
    }

    /** Works on the app's own processes only. */
    override fun kill(pid: Int) {
        Log.warn(TAG) { "end engine process $pid" }
        Process.killProcess(pid)
    }

    private fun gone() {
        if (!attached) return
        attached = false
        // Without this, Android would start the engine again on its own, and wait longer each time.
        unbind()
        session.detach()
    }

    private fun bind(flags: Int) {
        unbind()
        bound = true
        val found = context.bindService(EngineService.intent(context), connection, flags)
        Log.trace(TAG) { "bind with flags $flags: $found" }
    }

    private fun unbind() {
        if (bound) context.unbindService(connection)
        bound = false
    }

    private companion object {
        const val TAG = "EngineConnection"
    }
}
