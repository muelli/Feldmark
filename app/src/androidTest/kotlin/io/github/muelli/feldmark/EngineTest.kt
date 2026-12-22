// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Process
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.engine.EngineService
import io.github.muelli.feldmark.engine.IEngine
import io.github.muelli.feldmark.engine.IEngineListener
import io.github.muelli.feldmark.engine.Link
import io.github.muelli.feldmark.log.LogFiles
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Rule
import org.junit.Test

/** The real client in its own process, without a Proxmark. */
class EngineTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val lines = LinkedBlockingQueue<String>()
    private val codes = LinkedBlockingQueue<Int>()
    private val died = CountDownLatch(1)
    private var connection: ServiceConnection? = null

    private fun bind(): IEngine {
        val engines = LinkedBlockingQueue<IEngine>()
        val activity = compose.activity
        connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                engines += IEngine.Stub.asInterface(service)
            }

            override fun onServiceDisconnected(name: ComponentName) = died.countDown()
        }.also { activity.applicationContext.bindService(EngineService.intent(activity), it, Context.BIND_AUTO_CREATE) }
        val engine = checkNotNull(engines.poll(30, TimeUnit.SECONDS))
        engine.addListener(object : IEngineListener.Stub() {
            override fun onLine(id: Long, line: String) { lines += line }
            override fun onFinished(id: Long, code: Int, connected: Boolean) { codes += code }
            override fun onShutdown(lost: Boolean) = Unit
        })
        return engine
    }

    /** The session belongs to the app, so its state would reach the next test. */
    @After
    fun disconnect() {
        val session = (compose.activity.application as FeldmarkApplication).engine.session
        if (session.state.value.link != Link.NONE) session.disconnect()
        connection?.let { compose.activity.applicationContext.unbindService(it) }
    }

    /** Runs until a key press, like the client's long commands. */
    private fun endlessScript(): File =
        File(compose.activity.noBackupFilesDir, "endless.lua").apply {
            writeText("print('waiting')\nwhile not core.kbd_enter_pressed() do end\nprint('stopped')\n")
        }

    private fun waitForLine(text: String) {
        val seen = mutableListOf<String>()
        while (true) {
            val line = lines.poll(60, TimeUnit.SECONDS) ?: error("no \"$text\" in $seen")
            seen += line
            if (text in line) return
        }
    }

    @Test
    fun aLongCommandEndsOnStopAndTheNextOneRuns() {
        val engine = bind()
        engine.execute(1, "script run ${endlessScript().path}")
        waitForLine("waiting")
        assertThat(engine.pending()).isEqualTo(1)
        engine.abort(1)
        waitForLine("stopped")
        assertThat(codes.poll(30, TimeUnit.SECONDS)).isNotNull()
        engine.execute(2, "hw version")
        assertThat(codes.poll(60, TimeUnit.SECONDS)).isEqualTo(0)
    }

    @Test
    fun theClientFindsItsDictionaries() {
        val engine = bind()
        engine.execute(
            1,
            "hf iclass lookup --csn 9655a400f8ff12e0 --epurse f0ffffffffffffff --macs 0000000089cb984b -f iclass_default_keys.dic",
        )
        waitForLine("keys from dictionary file")
        assertThat(codes.poll(60, TimeUnit.SECONDS)).isNotNull()
    }

    @Test
    fun theUiGoesOnWhenTheEngineDies() {
        val engine = bind()
        val pid = engine.pid()
        assertThat(pid).isNotEqualTo(Process.myPid())
        engine.execute(1, "script run ${endlessScript().path}")
        waitForLine("waiting")
        Process.killProcess(pid)
        assertThat(died.await(30, TimeUnit.SECONDS)).isTrue()
        compose.onNodeWithText("No Proxmark connected").assertIsDisplayed()
    }

    @Test
    fun aRefusedConnectionIsReportedAndTheEngineEnds() {
        val session = (compose.activity.application as FeldmarkApplication).engine.session
        repeat(2) {
            session.connect("127.0.0.1:1")
            compose.waitUntil(60_000) { session.state.value.link == Link.FAILED }
        }
        compose.onNodeWithText("Connection failed", substring = true).assertIsDisplayed()
    }

    @Test
    fun theViewerMergesTheUiAndTheEngineProcess() {
        bind().execute(1, "hw version")
        assertThat(codes.poll(60, TimeUnit.SECONDS)).isEqualTo(0)

        compose.onNodeWithText("View log").performClick()
        // The viewer shows the end of the log, so look for the last line of the command.
        for (text in listOf("exit code 0", "ui Navigation")) {
            compose.waitUntil(30_000) {
                compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
            }
        }

        val dir = LogStorage(compose.activity).dir
        assertThat(LogFiles.processes(dir)).containsExactly("engine", "ui")
        assertThat(LogFiles.read(dir, 1000).map { it.time }).isInOrder()
    }
}
