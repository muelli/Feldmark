// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.engine

import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.parser.FirmwareMatch
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EngineSessionTest {
    private val host = FakeHost()
    private val session = host.session
    private val state get() = session.state.value

    @Test
    fun aConnectionStartsTheEngineAndAsksForTheFirmwareAndTheStatus() {
        session.connect("pm5.local")
        assertThat(state.link).isEqualTo(Link.CONNECTING)
        host.engine.finish()
        assertThat(state.link).isEqualTo(Link.CONNECTED)
        assertThat(state.running).isTrue()
        host.engine.finish()
        assertThat(state.running).isTrue()
        host.engine.ui.onLine(host.engine.lastId, "[#] Memory")
        host.engine.finish()
        assertThat(state.running).isFalse()
        assertThat(state.lines).containsExactly("[#] Memory")
        assertThat(host.engine.calls).containsExactly("connect pm5.local", "hw version", "hw status").inOrder()
    }

    private val mismatch = "[!] ARM firmware does not match the source at the time the client was compiled"

    @Test
    fun theFirmwareIsKnownUntilTheNextConnection() {
        session.connect("pm5.local")
        host.engine.finish()
        host.engine.ui.onLine(host.engine.lastId, "  OS......... Iceman/master/v4")
        host.engine.ui.onLine(host.engine.lastId, mismatch)
        host.engine.finish()
        assertThat(state.firmware).isEqualTo(FirmwareMatch.DIFFERENT)
        host.engine.finish()
        session.execute("hf search")
        host.engine.finish()
        assertThat(state.firmware).isEqualTo(FirmwareMatch.DIFFERENT)
        session.disconnect()
        host.die()
        session.connect("pm5.local")
        assertThat(state.firmware).isNull()
    }

    @Test
    fun aStopEndsTheQuestionsToANewProxmark() {
        session.connect("pm5.local")
        host.engine.finish()
        session.stop()
        host.engine.finish(code = -5)
        assertThat(state.running).isFalse()
        assertThat(host.engine.calls).containsExactly("connect pm5.local", "hw version", "abort").inOrder()
        session.execute("hf search")
        host.engine.finish()
        assertThat(state.running).isFalse()
        assertThat(host.engine.calls.last()).isEqualTo("hf search")
    }

    @Test
    fun aRefusedPhoneIsToldApartFromOtherFailures() {
        session.connect("ble:58:2A:BD:34:F1:82")
        host.engine.finish(code = IEngineListener.NOT_PAIRED, connected = false)
        assertThat(state.link).isEqualTo(Link.NOT_PAIRED)
        host.die()
        assertThat(state.link).isEqualTo(Link.NOT_PAIRED)
        assertThat(host.engines).hasSize(1)
    }

    @Test
    fun aLostConnectionIsShownWithoutACommand() {
        host.connected()
        host.engine.ui.onShutdown(true)
        assertThat(state.link).isEqualTo(Link.LOST)
        host.die()
        assertThat(state.link).isEqualTo(Link.LOST)
        assertThat(host.engines).hasSize(1)
    }

    @Test
    fun outputOfAnotherCommandIsNotShown() {
        host.connected()
        session.execute("hw version")
        host.engine.ui.onLine(host.engine.lastId - 1, "late")
        host.engine.ui.onLine(host.engine.lastId, "in time")
        assertThat(state.lines).containsExactly("in time")
    }

    @Test
    fun aFailedConnectionStaysVisibleAfterTheEngineEnds() {
        session.connect("pm5.local")
        host.engine.finish(connected = false)
        host.engine.ui.onShutdown(false)
        host.die()
        assertThat(state.link).isEqualTo(Link.FAILED)
        assertThat(host.engines).hasSize(1)
    }

    @Test
    fun theFirstStopAsksAndTheSecondEndsTheProcessAndReconnects() {
        host.connected()
        session.execute("hf mf autopwn")
        session.stop()
        assertThat(state.stopping).isTrue()
        assertThat(host.engine.calls.last()).isEqualTo("abort")
        assertThat(host.killed).isEmpty()
        session.stop()
        assertThat(host.killed).containsExactly(100)
        assertThat(state.link).isEqualTo(Link.RECONNECTING)
        assertThat(host.engine.calls).containsExactly("connect 192.168.43.17")
        host.engine.finish()
        assertThat(state).isEqualTo(EngineState(Link.CONNECTED, "192.168.43.17", console = state.console, start = state.start))
        // The command that ended the engine must not run again.
        assertThat(host.engine.calls).hasSize(1)
    }

    @Test
    fun aStoppedCommandLeavesTheConnection() {
        host.connected()
        session.execute("hf mf autopwn")
        session.stop()
        host.engine.finish(code = -5)
        assertThat(state.link).isEqualTo(Link.CONNECTED)
        assertThat(state.running).isFalse()
        assertThat(state.stopping).isFalse()
    }

    @Test
    fun anEngineThatDiesWhileConnectingAgainIsNotStartedForever() {
        host.connected()
        host.die()
        assertThat(host.engines).hasSize(2)
        host.die()
        assertThat(state.link).isEqualTo(Link.FAILED)
        assertThat(host.engines).hasSize(2)
    }

    @Test
    fun aLostProxmarkIsReported() {
        host.connected()
        session.execute("hf search")
        host.engine.finish(code = -4, connected = false)
        host.engine.ui.onShutdown(false)
        host.die()
        assertThat(state.link).isEqualTo(Link.LOST)
    }

    @Test
    fun afterADisconnectNothingReconnects() {
        host.connected()
        session.disconnect()
        assertThat(host.engine.calls.last()).isEqualTo("shutdown")
        host.die()
        assertThat(state.link).isEqualTo(Link.NONE)
        assertThat(host.engines).hasSize(1)
    }

    @Test
    fun aConnectionWhileTheOldEngineEndsWaitsForTheNewOne() {
        host.connected()
        session.disconnect()
        session.connect("pm5.local")
        assertThat(state.link).isEqualTo(Link.CONNECTING)
        host.die()
        assertThat(host.engines).hasSize(2)
        assertThat(host.engine.calls).containsExactly("connect pm5.local")
    }

    @Test
    fun aConnectionThatCrossesTheEndOfTheEngineIsRepeated() {
        session.connect("pm5.local")
        host.engine.finish(connected = false)
        session.connect("pm5.local")
        host.engine.ui.onShutdown(false)
        assertThat(state.link).isEqualTo(Link.CONNECTING)
        host.die()
        assertThat(host.engines).hasSize(2)
        assertThat(host.engine.calls).containsExactly("connect pm5.local")
    }

    @Test
    fun aConnectionAttemptCanBeCancelled() {
        session.connect("pm5.local")
        session.disconnect()
        assertThat(state.link).isEqualTo(Link.NONE)
        host.die()
        assertThat(state.link).isEqualTo(Link.NONE)
        assertThat(host.engines).hasSize(1)
    }

    @Test
    fun theConsoleDropsItsOldestLinesOnly() {
        host.connected()
        session.execute("hw version")
        val last = EngineState.MAX_LINES + 10
        repeat(last) { host.engine.ui.onLine(host.engine.lastId, "$it") }
        assertThat(state.console).hasSize(EngineState.MAX_LINES)
        assertThat(state.lines).isEqualTo(state.console)
        host.engine.finish()
        session.execute("hw tune")
        host.engine.ui.onLine(host.engine.lastId, "new")
        assertThat(state.console.takeLast(3)).containsExactly("${last - 1}", "pm5 --> hw tune", "new").inOrder()
        assertThat(state.lines).containsExactly("new")
    }

    @Test
    fun aNewUiFindsTheRunningEngine() {
        val engine = FakeEngine(pid = 7, address = "192.168.43.17", pending = 5)
        session.attach(engine)
        assertThat(state.link).isEqualTo(Link.CONNECTED)
        assertThat(state.running).isTrue()
        session.stop()
        assertThat(engine.calls).containsExactly("abort")
        engine.finish(code = -5)
        session.execute("hw status")
        assertThat(engine.lastId).isGreaterThan(5)
    }

    @Test
    fun ifAndroidRefusesToStartTheEngineTheConnectionFails() {
        val refused = FakeHost(answers = false).session
        refused.connect("pm5.local")
        assertThat(refused.state.value.link).isEqualTo(Link.FAILED)
    }
}
