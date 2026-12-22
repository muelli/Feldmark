// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

import io.github.muelli.feldmark.log.Log
import java.io.File
import java.io.IOException

data class Dictionary(val name: String, val keys: Int)

/** The user's own key dictionaries: text files with one key per line, as the client reads them. */
class DictionaryStore(private val root: File) {

    fun list(): List<Dictionary> =
        root.listFiles().orEmpty().filter { it.name.endsWith(SUFFIX) }.sortedBy { it.name }.map { Dictionary(it.name, countKeys(it.readText())) }

    /** Null if there is no key in [content]. Never replaces a dictionary. */
    fun add(name: String, content: ByteArray): Dictionary? {
        val keys = countKeys(content.decodeToString())
        if (keys == 0) return null
        if (!root.isDirectory && !root.mkdirs()) throw IOException("cannot create a folder")
        val file = root.unused(safeName(name.removeSuffix(".txt").removeSuffix(SUFFIX)) + SUFFIX)
        file.replaceContent(content)
        Log.info(TAG) { "added a dictionary with $keys keys" }
        return Dictionary(file.name, keys)
    }

    fun read(name: String): ByteArray = root.member(name).readBytes()

    fun delete(name: String) {
        if (!root.member(name).delete()) throw IOException("cannot delete a dictionary")
        Log.info(TAG) { "deleted a dictionary" }
    }

    companion object {
        private const val TAG = "DictionaryStore"
        const val SUFFIX = ".dic"

        /** 4 to 32 bytes at the start of the line. The client ignores all other lines too. */
        private val KEY = Regex("(?:[0-9A-Fa-f]{2}){4,32}(?![0-9A-Za-z]).*")

        fun countKeys(text: String): Int = text.lineSequence().count(KEY::matches)
    }
}
