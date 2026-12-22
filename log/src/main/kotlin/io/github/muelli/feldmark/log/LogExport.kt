// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.log

import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Writes all log files into a zip: `about.txt` and one `<process>.log` per process. */
object LogExport {
    fun write(dir: File, out: OutputStream, about: String, redact: Boolean) {
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("about.txt"))
            zip.write("$about\nKeys and dumps redacted: ${if (redact) "yes" else "no"}\n".toByteArray())
            zip.closeEntry()
            for (process in LogFiles.processes(dir)) {
                zip.putNextEntry(ZipEntry("$process.log"))
                LogFiles.forEachLine(dir, process) { line ->
                    val text = if (redact) redacted(line) else line
                    zip.write((text + "\n").toByteArray())
                }
                zip.closeEntry()
            }
        }
    }

    private fun redacted(line: String) =
        LogEntry.parse(line)?.let { Redactor.redact(it).toLine() } ?: "[incomplete line redacted]"
}
