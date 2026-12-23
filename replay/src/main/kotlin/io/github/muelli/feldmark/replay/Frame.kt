// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.replay

import java.io.EOFException
import java.io.InputStream

/** One message of the protocol between the client and the Proxmark (`include/pm3_cmd.h`). */
class Frame(val bytes: ByteArray) {
    private val magic = bytes.decodeToString(0, 4)

    /** Tells which operation a request asks for, and which one a reply belongs to. */
    val command: Int = when (magic) {
        REQUEST -> short(6)
        REPLY -> short(8)
        else -> short(0)
    }

    private fun short(at: Int) = (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8)

    /** How many bytes after the head are the same as in [other], up to the first difference. */
    internal fun common(other: Frame): Int =
        (DATA until minOf(bytes.size, other.bytes.size)).takeWhile { bytes[it] == other.bytes[it] }.size

    override fun equals(other: Any?) = other is Frame && bytes.contentEquals(other.bytes)
    override fun hashCode() = bytes.contentHashCode()
    override fun toString() = "%04x, %d bytes".format(command, bytes.size)

    companion object {
        private const val REQUEST = "PM3a"
        private const val REPLY = "PM3b"
        private const val HEAD = 6 // magic, length
        private const val DATA = 8 // and command
        private const val REQUEST_OVERHEAD = 10 // and command, checksum
        private const val OLD_BYTES = 544 // the format without a magic

        /** Reads one request. Null at the end of the stream. */
        fun readRequest(input: InputStream): Frame? {
            val head = input.readNBytes(HEAD)
            if (head.isEmpty()) return null
            if (head.size < HEAD) throw EOFException()
            val size = if (head.decodeToString(0, 4) == REQUEST) {
                val length = (head[4].toInt() and 0xFF) or ((head[5].toInt() and 0x7F) shl 8)
                REQUEST_OVERHEAD + length
            } else {
                OLD_BYTES
            }
            val rest = input.readNBytes(size - HEAD)
            if (rest.size < size - HEAD) throw EOFException()
            return Frame(head + rest)
        }
    }
}
