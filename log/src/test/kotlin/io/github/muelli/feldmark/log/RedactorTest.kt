// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.log

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.util.zip.ZipInputStream
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RedactorTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun keysDumpsAndPasswordsGo() {
        val secrets = mapOf(
            "[+] found valid key [ A0A1A2A3A4A5 ]" to "A0A1A2",
            "[+] found valid key [ \u001B[32mA0A1A2A3A4A5\u001B[0m ]" to "A0A1A2",
            "[=]   0 | 04 A1 B2 C3 D4 08 04 00 | secret.." to "secret",
            "[=]   0 | \u001B[31m04\u001B[0m A1 \u001B[31mB2\u001B[0m C3" to "B2",
            "[+]  UID: 04 A1 B2 C3" to "B2",
            "[+] 04:A1:B2:C3" to "B2",
            "key 0xA0, 0xA1, 0xA2, 0xA3" to "A2",
            "rx 3 bytes: 04 A1 B2" to "A1",
            "hf mf rdbl --blk 0 -k a0a1a2a3a4a5" to "a0a1a2",
            "wifi --pass \"my secret\" --name x" to "secret",
            "wifi --password=hunter2" to "hunter2",
            "lf t55xx protect --newpwd 1234" to "1234",
            "passkey: 123456" to "123456",
            "pm5 bwm wifi on --ssid \"Phone\" --pwd \"a secret of mine\"" to "secret",
            "pm5 bwm wifi on --ssid \"Phone\" --pwd it'sFine\"" to "sFine",
            "command: pm5 bwm ble pairing --on -k 482913" to "482913",
            "[=] Pairing............. required, passkey 482913" to "482913",
            "hw connect ble:58:2A:BD:34:F1:82" to "58:2A",
            "Password is hunter2" to "hunter2",
            "line one\nkey A0A1A2A3A4A5" to "A0A1A2",
            "MHcCAQEEIIr1cSgXqkVhZ0m1Qp7sVx2n9TfWb3yLdE5KuRzGoAoGCCqGSM49" to "MHcCAQEE",
        )
        for ((text, secret) in secrets) {
            assertWithMessage(text).that(Redactor.redact(text)).doesNotContain(secret)
        }
    }

    @Test
    fun whatHelpsWithABugReportStays() {
        for (text in listOf(
            "exit code -10 after 1234 ms",
            "Prng detection: weak",
            "hf mf autopwn --1k",
            "connected to 192.168.43.17:18888, MTU 517",
            "Settings -> Log",
        )) {
            assertThat(Redactor.redact(text)).isEqualTo(text)
        }
        assertThat(Redactor.redact("found valid key [ A0A1A2A3A4A5 ]"))
            .isEqualTo("found valid key [ [12 hex digits redacted] ]")
    }

    @Test
    fun anExportHoldsAllProcessesAndIsRedactedOnRequest() {
        val dir = File(folder.root, "log")
        for (process in listOf("ui", "engine")) {
            RotatingLogFile(dir, process).use {
                it.write(LogEntry(Instant.EPOCH, LogLevel.INFO, process, "main", "Test", "key A0A1A2A3A4A5"))
            }
        }
        LogFiles.of(dir, "ui").single().appendText("cut off A0A1A2A3A4A5")

        val redacted = export(dir, redact = true)
        assertThat(redacted.keys).containsExactly("about.txt", "engine.log", "ui.log")
        assertThat(redacted.getValue("about.txt")).contains("redacted: yes")
        assertThat(redacted.values.joinToString()).doesNotContain("A0A1A2")
        assertThat(redacted.getValue("engine.log")).contains("Test")

        val complete = export(dir, redact = false)
        assertThat(complete.getValue("about.txt")).contains("redacted: no")
        assertThat(complete.getValue("engine.log")).contains("A0A1A2A3A4A5")
    }

    private fun export(dir: File, redact: Boolean): Map<String, String> {
        val bytes = ByteArrayOutputStream()
        LogExport.write(dir, bytes, "Feldmark test", redact)
        return ZipInputStream(bytes.toByteArray().inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes().decodeToString() }
        }
    }
}
