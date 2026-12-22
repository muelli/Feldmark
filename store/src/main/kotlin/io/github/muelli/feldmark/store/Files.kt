// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

import java.io.File
import java.io.IOException

private const val MAX_NAME = 80
private val UNSAFE = Regex("[^A-Za-z0-9._-]+")

/** A name from another app, made safe for a folder of ours and for the client's command line. */
internal fun safeName(name: String): String =
    UNSAFE.replace(name.substringAfterLast('/').substringAfterLast('\\'), "_").trimStart('.', '-').takeLast(MAX_NAME).ifEmpty { "file" }

/** A file in this folder that does not exist yet: `dump.bin`, `dump-2.bin`, ... */
internal fun File.unused(name: String): File {
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    return generateSequence(1) { it + 1 }
        .map { resolve(if (it == 1) name else "${name.take(dot)}-$it${name.drop(dot)}") }
        .first { !it.exists() }
}

/** Either the old or the new content survives a crash, never a part. */
internal fun File.replaceContent(bytes: ByteArray) {
    val new = File(parentFile, "$name.new")
    new.writeBytes(bytes)
    if (!new.renameTo(this)) throw IOException("cannot replace a file")
}

/** The file [name] in this folder. Refuses names that lead elsewhere. */
internal fun File.member(name: String): File {
    require(name == safeName(name)) { "Not a file name of this folder" }
    return resolve(name)
}
