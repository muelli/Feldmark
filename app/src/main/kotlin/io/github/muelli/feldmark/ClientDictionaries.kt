// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.Context
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.store.Dictionary
import io.github.muelli.feldmark.store.DictionaryStore
import java.io.File

/** The key dictionaries that come with the client. They are assets of the app; the client needs files. */
class ClientDictionaries(private val context: Context) {
    private val names get() = context.assets.list("").orEmpty().filter { it.endsWith(DictionaryStore.SUFFIX) }.sorted()

    fun list(): List<Dictionary> = names.map { Dictionary(it, DictionaryStore.countKeys(read(it).decodeToString())) }

    fun read(name: String): ByteArray = context.assets.open(name).use { it.readBytes() }

    /** Copies them to where the client looks for them, once after each installation of the app. [home] is the client's. */
    fun install(home: File) {
        val folder = home.resolve(".proxmark3/dictionaries")
        val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        val mark = folder.resolve("installed")
        if (mark.exists() && mark.readText() == installed) return
        folder.deleteRecursively()
        folder.mkdirs()
        val names = names
        names.forEach { folder.resolve(it).writeBytes(read(it)) }
        mark.writeText(installed)
        Log.info("Dictionaries") { "installed ${names.size} dictionaries of the client" }
    }
}
