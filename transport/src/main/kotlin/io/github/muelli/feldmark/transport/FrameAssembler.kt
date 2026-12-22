// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.transport

/**
 * Holds the pieces of a reply back until it is complete. The client takes a local socket for a USB port
 * and drops a reply that pauses for more than 20 ms, but BLE delivers one in several notifications.
 * Bytes that do not start a reply (`PM3b`, see `include/pm3_cmd.h`) pass at once.
 */
class FrameAssembler(private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private var held = ByteArray(0)
    private var last = 0L

    /** Returns what can go to the client now. It may be empty. */
    fun add(bytes: ByteArray): ByteArray {
        val now = clock()
        // The rest of that reply was lost. The client must see the damage, or it would wait for ever.
        val stale = if (held.isNotEmpty() && now - last > STALE_MS) held else ByteArray(0)
        if (stale.isNotEmpty()) held = ByteArray(0)
        last = now
        held += bytes
        var end = 0
        while (end < held.size) {
            val size = frameSize(end) ?: break
            if (size > held.size - end) break
            end += size
        }
        val ready = stale + held.copyOf(end)
        held = held.copyOfRange(end, held.size)
        return ready
    }

    /** The size of the frame at [at], or null if its head is not complete. */
    private fun frameSize(at: Int): Int? {
        val rest = held.size - at
        for (i in 0 until minOf(rest, MAGIC.size)) {
            if (held[at + i] != MAGIC[i]) return rest
        }
        if (rest < HEAD) return null
        val length = (held[at + 4].toInt() and 0xFF) or ((held[at + 5].toInt() and 0x7F) shl 8)
        return if (length > MAX_DATA) rest else OVERHEAD + length
    }

    private companion object {
        val MAGIC = "PM3b".encodeToByteArray()
        const val HEAD = 6 // magic, length
        const val OVERHEAD = 12 // and status, reason, command, checksum
        const val MAX_DATA = 8192 // more than any firmware sends
        const val STALE_MS = 3000
    }
}
