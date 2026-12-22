// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import io.github.muelli.feldmark.log.Log

/** Debug builds only: stands in for the engine process until the real one exists (WP3). */
class DummyEngineService : Service() {
    override fun onBind(intent: Intent): IBinder {
        Log.trace("DummyEngine") { "command: hw status" }
        Log.frame("DummyEngine", "tx", byteArrayOf(0x50, 0x4D, 0x33, 0x61))
        return Binder()
    }

    override fun onDestroy() {
        Log.trace("DummyEngine") { "stopped" }
        super.onDestroy()
    }
}
