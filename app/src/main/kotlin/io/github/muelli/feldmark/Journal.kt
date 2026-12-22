// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import io.github.muelli.feldmark.engine.EndedCommand
import io.github.muelli.feldmark.engine.EngineSession
import io.github.muelli.feldmark.engine.Purpose
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.parser.Tag
import io.github.muelli.feldmark.store.Action
import io.github.muelli.feldmark.store.Card
import io.github.muelli.feldmark.store.Engagement
import io.github.muelli.feldmark.store.EngagementLog
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What a command is for, and the cards that it is about. */
class Deed(val action: Action, val card: Card? = null, val target: Tag? = null) : Purpose()

/** Writes everything that the Proxmark does into the engagement log. [io] must run one thing at a time, in order. */
class Journal(private val log: EngagementLog, private val scope: CoroutineScope, private val io: CoroutineDispatcher) {

    fun follow(session: EngineSession) {
        session.onEnd = ::command
    }

    private fun command(command: EndedCommand) {
        val connecting = command.purpose == null && command.text.startsWith("connect ")
        val deed = command.purpose as? Deed ?: Deed(if (connecting) Action.CONNECT else Action.COMMAND)
        val result = command.result
        val words = when {
            // The client gives the code of a success even then.
            !command.connected -> if (connecting) "failed" else "connection lost"
            result == null -> "connection lost"
            result.stopped -> "stopped"
            result.code == 0 -> "ok"
            else -> "error ${result.code}"
        }
        write(entry(deed, command.start).copy(command = command.text, result = words, duration = command.duration))
    }

    /** How the whole action ended. [found]: the tags that it came upon. */
    fun outcome(deed: Deed, result: String, found: List<Tag> = emptyList()) {
        val entry = entry(deed, Instant.now()).copy(result = result)
        write(if (found.isEmpty()) entry else entry.copy(target = found.joinToString(", ", transform = ::nameOf)))
    }

    private fun entry(deed: Deed, time: Instant) = Engagement(
        time = time,
        action = deed.action,
        card = deed.card?.id.orEmpty(),
        cardName = deed.card?.name.orEmpty(),
        target = deed.target?.let(::nameOf).orEmpty(),
    )

    private fun write(entry: Engagement) {
        scope.launch(io) {
            try {
                log.append(entry)
            } catch (e: IOException) {
                Log.error(TAG, e) { "cannot write the engagement log" }
            }
        }
    }

    companion object {
        private const val TAG = "Journal"

        fun nameOf(tag: Tag) = listOfNotNull(tag.name, Card.numberOf(tag)).joinToString(" ")
        fun words(status: Enum<*>) = status.name.lowercase().replace('_', ' ')
    }
}
