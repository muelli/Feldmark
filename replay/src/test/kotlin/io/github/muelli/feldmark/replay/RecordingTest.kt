// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.replay

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class RecordingTest {
    private fun Recording.commands() = exchanges.map { exchange -> exchange.request.command to exchange.replies.map { it.command } }

    @Test
    fun repliesFollowTheirRequest() {
        val recording = Recording.parse("# a comment\n\n> ${request(1)}\n< ${reply(1)}\n> ${request(2)}\n< ${reply(2)}\n")
        assertThat(recording.commands()).containsExactly(1 to listOf(1), 2 to listOf(2)).inOrder()
    }

    @Test
    fun aReplyFindsItsRequestWhenTheClientDidNotWait() {
        val recording = Recording.parse("> ${request(1)}\n> ${request(2)}\n< ${reply(1)}\n< ${reply(2)}\n")
        assertThat(recording.commands()).containsExactly(1 to listOf(1), 2 to listOf(2)).inOrder()
    }

    @Test
    fun equalRequestsInARowGetOneReplyEach() {
        val recording = Recording.parse("> ${request(1)}\n> ${request(1)}\n< ${reply(1)}\n< ${reply(1)}\n")
        assertThat(recording.commands()).containsExactly(1 to listOf(1), 1 to listOf(1)).inOrder()
    }

    @Test
    fun messagesAndDataBelongToTheRequestInWork() {
        val recording = Recording.parse(
            "> ${request(1)}\n< ${reply(9)}\n< ${reply(1)}\n< ${reply(1)}\n> ${request(2)}\n< ${reply(9)}\n< ${reply(2)}\n",
        )
        assertThat(recording.commands()).containsExactly(1 to listOf(9, 1, 1), 2 to listOf(9, 2)).inOrder()
    }

    @Test
    fun aRequestMayHaveNoReply() {
        val recording = Recording.parse("> ${request(1)}\n> ${request(2)}\n< ${reply(2)}\n")
        assertThat(recording.commands()).containsExactly(1 to emptyList<Int>(), 2 to listOf(2)).inOrder()
    }

    /** As in `hf 14a sniff -i`: the device answers when the client stops it, and then sends data again. */
    @Test
    fun theAnswerAfterAStopWaitsForTheStop() {
        val stop = 0x0118
        val recording = Recording.parse(
            "> ${request(1)}\n< ${reply(9)}\n> ${request(stop)}\n< ${reply(1)}\n> ${request(2)}\n< ${reply(9)}\n< ${reply(2)}\n",
        )
        assertThat(recording.commands()).containsExactly(1 to listOf(9), stop to listOf(1), 2 to listOf(9, 2)).inOrder()
    }

    @Test
    fun otherTextIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { Recording.parse("504d\n") }
    }
}
