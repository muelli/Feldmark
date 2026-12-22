// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import com.google.common.truth.Truth.assertThat
import io.github.muelli.feldmark.engine.EngineState
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.Tag
import org.junit.Test

class FeelTest {

    private val tag = Tag(Family.EM410X, "EM410x", "0102030405")

    @Test
    fun aSearch() {
        val searching = IdentifyState(IdentifyStatus.LOW_FREQUENCY)
        val found = searching.copy(tags = listOf(tag))
        assertThat(feel(searching, found)).isEqualTo(Feel.GOOD)
        assertThat(feel(found, found.copy(status = IdentifyStatus.DONE))).isNull()
        assertThat(feel(searching, searching.copy(status = IdentifyStatus.DONE))).isEqualTo(Feel.BAD)
        assertThat(feel(found, IdentifyState(IdentifyStatus.HIGH_FREQUENCY))).isNull()
        assertThat(feel(searching, searching.copy(status = IdentifyStatus.STOPPED))).isNull()
        assertThat(feel(searching, searching.copy(status = IdentifyStatus.INCOMPLETE))).isEqualTo(Feel.BAD)
    }

    @Test
    fun work() {
        val running = WorkProgressed(WorkKind.FIND_KEYS, WorkStatus.RUNNING, 2)
        assertThat(feel(running, running.copy(known = 3))).isEqualTo(Feel.GOOD)
        assertThat(feel(running, running.copy(status = WorkStatus.DONE))).isEqualTo(Feel.GOOD)
        assertThat(feel(running, running.copy(status = WorkStatus.NO_CARD))).isEqualTo(Feel.BAD)
        assertThat(feel(running, running.copy(status = WorkStatus.STOPPED))).isNull()
        // An import of keys is not news.
        val ended = running.copy(status = WorkStatus.DONE)
        assertThat(feel(ended, ended.copy(known = 9))).isNull()
    }

    @Test
    fun aSniff() {
        val reading = SniffState(status = SniffStatus.READING)
        assertThat(feel(reading, reading.copy(status = SniffStatus.DONE))).isEqualTo(Feel.GOOD)
        assertThat(feel(reading, reading.copy(status = SniffStatus.NOTHING))).isEqualTo(Feel.BAD)
        assertThat(feel(SniffState(status = SniffStatus.LISTENING), reading)).isNull()
    }

    @Test
    fun aCommand() {
        val running = EngineState(running = true)
        assertThat(feel(running, EngineState(failed = true))).isEqualTo(Feel.BAD)
        assertThat(feel(running, EngineState())).isNull()
        assertThat(feel(EngineState(failed = true), EngineState(failed = true))).isNull()
    }
}
