// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

import com.google.common.truth.Truth.assertThat
import java.time.Duration
import java.time.Instant
import kotlin.io.path.createTempDirectory
import org.junit.After
import org.junit.Test

class EngagementLogTest {
    private val folder = createTempDirectory().toFile()
    private val file = folder.resolve("new/engagement.log")
    private val log = EngagementLog(file)
    private val time = Instant.parse("2026-12-22T20:00:00.123Z")
    private val dump = Engagement(
        time, Action.DUMP, "iclass-1a2b", "Office, \"main\"", command = "hf iclass dump -k AEA684A6DAB23278", result = "ok",
        duration = Duration.ofMillis(1500),
    )

    @After
    fun clean() { folder.deleteRecursively() }

    @Test
    fun entriesComeBackAsTheyWere() {
        assertThat(log.list()).isEmpty()
        val strange = Engagement(time, Action.COMMAND, command = "a\tb\\n\nc\\", result = "")
        log.append(dump)
        log.append(strange)
        assertThat(EngagementLog(file).list()).containsExactly(dump, strange).inOrder()
        log.delete()
        assertThat(log.list()).isEmpty()
    }

    @Test
    fun aBrokenLineDoesNotHideTheOthers() {
        log.append(dump)
        file.appendText("2026-12-22T20:00\tDUMP\n" + "x\t".repeat(7) + "0\n")
        log.append(dump)
        assertThat(log.list()).containsExactly(dump, dump)
    }

    @Test
    fun csv() {
        val lines = EngagementFormat.CSV.export(listOf(dump.copy(cardName = "=1+1"), dump), redact = false).decodeToString().split("\r\n")
        assertThat(lines[0]).isEqualTo("time,action,card,card_name,target,command,result,milliseconds")
        assertThat(lines[1]).isEqualTo("2026-12-22T20:00:00.123Z,dump,iclass-1a2b,'=1+1,,hf iclass dump -k AEA684A6DAB23278,ok,1500")
        assertThat(lines[2]).contains(",\"Office, \"\"main\"\"\",")
        assertThat(lines).hasSize(4)
    }

    @Test
    fun json() {
        val text = EngagementFormat.JSON.export(listOf(dump, dump.copy(cardName = "a\nb")), redact = false).decodeToString()
        assertThat(text).startsWith("[\n  {\"time\": \"2026-12-22T20:00:00.123Z\", \"action\": \"dump\", \"card\": \"iclass-1a2b\", \"card_name\": \"Office, \\\"main\\\"\"")
        assertThat(text).contains("\"milliseconds\": 1500},\n")
        assertThat(text).contains("a\\u000ab")
        assertThat(EngagementFormat.JSON.export(emptyList(), redact = true).decodeToString()).isEqualTo("[\n\n]\n")
    }

    @Test
    fun anExportKeepsTheCardButNotTheKey() {
        for (format in EngagementFormat.entries) {
            val typed = dump.copy(command = "hf mf restore -k FFFFFFFFFFFF")
            val text = format.export(listOf(dump, typed), redact = true).decodeToString()
            assertThat(text).doesNotContain("AEA684")
            assertThat(text).doesNotContain("FFFF")
            assertThat(text).contains("iclass-1a2b")
        }
    }
}
