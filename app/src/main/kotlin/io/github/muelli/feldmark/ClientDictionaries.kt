// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.Context
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.store.Dictionary
import io.github.muelli.feldmark.store.DictionaryStore
import java.io.File

/** The key dictionaries and other data that come with the client. They are assets of the app; the client needs files. */
class ClientDictionaries(private val context: Context) {
    private val names get() = context.assets.list("").orEmpty().filter { it.endsWith(DictionaryStore.SUFFIX) }.sorted()

    fun list(): List<Dictionary> = names.map { Dictionary(it, DictionaryStore.countKeys(read(it).decodeToString())) }

    fun read(name: String): ByteArray = context.assets.open(name).use { it.readBytes() }

    /** Copies all to where the client looks for it, once after each installation of the app. [home] is the client's. */
    fun install(home: File) {
        val folder = home.resolve(".proxmark3")
        val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        val mark = folder.resolve("installed")
        if (mark.exists() && mark.readText() == installed) return
        // Without the mark, an interrupted copy starts again.
        mark.delete()
        val dictionaries = folder.resolve("dictionaries")
        val resources = folder.resolve(RESOURCES)
        listOf(dictionaries, resources).forEach { it.deleteRecursively() }
        names.forEach { copy(it, dictionaries.resolve(it)) }
        copy(RESOURCES, resources)
        mark.writeText(installed)
        Log.info("ClientData") { "installed ${dictionaries.list()?.size} dictionaries and ${resources.walk().count { it.isFile }} data files" }
    }

    private fun copy(asset: String, to: File) {
        val children = context.assets.list(asset).orEmpty()
        if (children.isEmpty()) {
            to.parentFile?.mkdirs()
            context.assets.open(asset).use { from -> to.outputStream().use { from.copyTo(it) } }
        } else {
            children.forEach { copy("$asset/$it", to.resolve(it)) }
        }
    }

    private companion object {
        const val RESOURCES = "resources"
    }
}
