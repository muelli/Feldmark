// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.log

import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.time.Instant
import org.junit.Test

class LogTest {
    private val entries = mutableListOf<LogEntry>()

    @Test
    fun aMessageBelowTheLevelIsNeverBuilt() {
        Log.install("ui", LogLevel.INFO, listOf(LogSink(entries::add)))
        Log.trace("Test") { error("built") }
        Log.info("Test") { "kept" }
        assertThat(entries.map { it.message }).containsExactly("kept")
    }

    @Test
    fun theLevelCanChangeWhileRunning() {
        Log.install("ui", LogLevel.INFO, listOf(LogSink(entries::add)))
        Log.level = LogLevel.TRACE
        Log.trace("Test") { "kept" }
        assertThat(entries.single().level).isEqualTo(LogLevel.TRACE)
    }

    @Test
    fun anEntryNamesProcessThreadAndTag() {
        Log.install("engine", LogLevel.TRACE, listOf(LogSink(entries::add)))
        Log.warn("Queue", IOException("gone")) { "failed" }
        val entry = entries.single()
        assertThat(entry.process).isEqualTo("engine")
        assertThat(entry.thread).isEqualTo(Thread.currentThread().name)
        assertThat(entry.tag).isEqualTo("Queue")
        assertThat(entry.message).startsWith("failed\njava.io.IOException: gone")
    }

    @Test
    fun aFrameIsAHexDumpWithDirectionAndLength() {
        Log.install("engine", LogLevel.TRACE, listOf(LogSink(entries::add)))
        Log.frame("Ble", "tx", byteArrayOf(4, 0xA1.toByte(), 0xB2.toByte()))
        assertThat(entries.single().message).isEqualTo("tx 3 bytes: 04 A1 B2")
    }

    @Test
    fun aFailingSinkStopsNeitherTheAppNorTheOtherSinks() {
        Log.install("ui", LogLevel.TRACE, listOf(LogSink { throw IOException("disk full") }, LogSink(entries::add)))
        Log.info("Test") { "kept" }
        assertThat(entries).hasSize(1)
    }

    @Test
    fun aLineRoundTrips() {
        val entry = LogEntry(
            Instant.parse("2026-12-22T10:28:50.120Z"), LogLevel.DEBUG, "ui", "main thread", "Tag",
            "tab\there\nC:\\temp\\new\r",
        )
        assertThat(entry.toLine()).startsWith("2026-12-22T10:28:50.120Z\tD\tui\tmain thread\tTag\ttab\\there")
        assertThat(entry.toLine()).doesNotContain("\n")
        assertThat(LogEntry.parse(entry.toLine())).isEqualTo(entry)
    }

    @Test
    fun aCutOffLineIsNoEntry() {
        assertThat(LogEntry.parse("2026-12-22T10:28:50.120Z\tD\tui")).isNull()
        assertThat(LogEntry.parse("")).isNull()
    }
}
