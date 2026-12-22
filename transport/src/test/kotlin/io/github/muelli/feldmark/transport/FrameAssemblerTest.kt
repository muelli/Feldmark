// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.transport

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FrameAssemblerTest {
    private var now = 0L
    private val frames = FrameAssembler { now }

    private val small = "504d33620080000009016233".hexToByteArray()
    private val large = "504d33622c8100000901".hexToByteArray() + ByteArray(300) { it.toByte() } + "6233".hexToByteArray()

    private fun add(bytes: ByteArray) = frames.add(bytes).toHexString()

    @Test
    fun aReplyInPiecesArrivesWhole() {
        assertThat(add(large.copyOf(3))).isEmpty()
        assertThat(add(large.copyOfRange(3, 200))).isEmpty()
        assertThat(add(large.copyOfRange(200, large.size))).isEqualTo(large.toHexString())
    }

    @Test
    fun severalRepliesInOnePiece() {
        assertThat(add(small + large + small.copyOf(5))).isEqualTo((small + large).toHexString())
        assertThat(add(small.copyOfRange(5, small.size))).isEqualTo(small.toHexString())
    }

    @Test
    fun otherBytesPassAtOnce() {
        assertThat(add(byteArrayOf(1, 2, 3))).isEqualTo("010203")
        assertThat(add("504d3361".hexToByteArray())).isEqualTo("504d3361")
        assertThat(add("504d3362ffff".hexToByteArray())).isEqualTo("504d3362ffff")
    }

    @Test
    fun aReplyThatNeverEndsDoesNotSwallowTheNext() {
        assertThat(add(small.copyOf(8))).isEmpty()
        now += 3001
        assertThat(add(small)).isEqualTo((small.copyOf(8) + small).toHexString())
    }
}
