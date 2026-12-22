// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

class ImportedFile(val name: String, val content: ByteArray)

/** Files that the user picked in Android's file dialog. Both calls may throw anything: any app can be behind the address. */
interface UserFiles {
    fun read(source: Uri): ImportedFile
    fun write(target: Uri, content: ByteArray)
}

class AndroidUserFiles(private val resolver: ContentResolver) : UserFiles {
    override fun read(source: Uri): ImportedFile {
        val name = resolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        val content = resolver.openInputStream(source)?.use(::readLimited) ?: throw IOException("no stream")
        return ImportedFile(name ?: "file", content)
    }

    override fun write(target: Uri, content: ByteArray) {
        val out = resolver.openOutputStream(target, "wt") ?: throw IOException("no stream")
        out.use { it.write(content) }
    }

    /** Stops early, so that a huge file does not fill the memory. */
    private fun readLimited(source: InputStream): ByteArray {
        val content = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = source.read(buffer)
            if (count < 0) return content.toByteArray()
            content.write(buffer, 0, count)
            if (content.size() > MAX_BYTES) throw IOException("the file is too large")
        }
    }

    private companion object {
        /** The largest dictionary of the client has 7 MB. */
        const val MAX_BYTES = 16 * 1024 * 1024
    }
}
