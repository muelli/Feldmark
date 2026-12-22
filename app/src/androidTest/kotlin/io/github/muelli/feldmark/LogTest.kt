// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.log.LogFiles
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Rule
import org.junit.Test

/** The UI and an engine in its own process write separate files, and the viewer merges them. */
class LogTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun theViewerMergesTheUiAndTheEngineProcess() {
        val bound = CountDownLatch(1)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) = bound.countDown()
            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        val activity = compose.activity
        activity.bindService(Intent(activity, DummyEngineService::class.java), connection, Context.BIND_AUTO_CREATE)
        assertThat(bound.await(30, TimeUnit.SECONDS)).isTrue()
        activity.unbindService(connection)

        compose.onNodeWithText("View log").performClick()
        compose.waitUntil(30_000) { compose.onAllNodes(hasText("hw status", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(30_000) { compose.onAllNodesWithText("ui Navigation", substring = true).fetchSemanticsNodes().isNotEmpty() }

        val dir = LogStorage(activity).dir
        assertThat(LogFiles.processes(dir)).containsExactly("engine", "ui")
        val times = LogFiles.read(dir, 1000).map { it.time }
        assertThat(times).isInOrder()
    }
}
