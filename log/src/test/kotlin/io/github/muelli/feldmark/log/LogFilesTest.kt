// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.log

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LogFilesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val dir get() = File(folder.root, "log")

    private fun entry(process: String, millis: Long, message: String = "$process $millis") =
        LogEntry(Instant.ofEpochMilli(millis), LogLevel.TRACE, process, "main", "Test", message)

    @Test
    fun entriesOfAllProcessesAreMergedByTime() {
        RotatingLogFile(dir, "ui").use { ui ->
            RotatingLogFile(dir, "engine").use { engine ->
                ui.write(entry("ui", 1))
                engine.write(entry("engine", 2))
                ui.write(entry("ui", 3))
            }
        }
        assertThat(LogFiles.read(dir, 10).map { it.message }).containsExactly("ui 1", "engine 2", "ui 3").inOrder()
        assertThat(LogFiles.read(dir, 2).map { it.message }).containsExactly("engine 2", "ui 3").inOrder()
    }

    @Test
    fun theFilterLooksPastTheLimit() {
        RotatingLogFile(dir, "ui").use { ui -> (1L..100L).forEach { ui.write(entry("ui", it)) } }
        assertThat(LogFiles.read(dir, 5) { it.message == "ui 3" }).hasSize(1)
    }

    @Test
    fun onlyAsManyFilesAreReadAsNeeded() {
        RotatingLogFile(dir, "ui", maxBytes = 200, maxFiles = 50).use { ui ->
            (1L..100L).forEach { ui.write(entry("ui", it)) }
        }
        var seen = 0
        val newest = LogFiles.read(dir, 5) { seen++; true }
        assertThat(newest.map { it.message }).containsExactly("ui 96", "ui 97", "ui 98", "ui 99", "ui 100").inOrder()
        assertThat(seen).isLessThan(20)
    }

    @Test
    fun anHourOfTransfersFits() {
        // Measured over Bluetooth: 7.4 MB in 15 minutes.
        RotatingLogFile(dir, "ui").use { ui -> (1L..36L).forEach { ui.write(entry("ui", it, "x".repeat(1_000_000))) } }
        assertThat(LogFiles.read(dir, 1) { it.message.startsWith("x") && it.time.toEpochMilli() == 1L }).hasSize(1)
    }

    @Test
    fun aFullFileIsFollowedByANewOneAndTheOldestGoes() {
        RotatingLogFile(dir, "ui", maxBytes = 200, maxFiles = 3).use { ui ->
            (1L..100L).forEach { ui.write(entry("ui", it)) }
        }
        val files = LogFiles.of(dir, "ui")
        assertThat(files).hasSize(3)
        assertThat(files.all { it.length() in 1..200 }).isTrue()
        assertThat(LogFiles.read(dir, 100).last().message).isEqualTo("ui 100")
    }

    @Test
    fun aRestartedProcessAppendsAndSurvivesACutOffLine() {
        RotatingLogFile(dir, "ui").use { it.write(entry("ui", 1)) }
        LogFiles.of(dir, "ui").single().appendText("2026-12-22T10:2")
        RotatingLogFile(dir, "ui").use { it.write(entry("ui", 2)) }
        assertThat(LogFiles.of(dir, "ui")).hasSize(1)
        assertThat(LogFiles.read(dir, 10).map { it.message }).containsExactly("ui 1", "ui 2").inOrder()
    }

    @Test
    fun aMissingFolderIsAnEmptyLog() {
        assertThat(LogFiles.read(dir, 10)).isEmpty()
    }
}
