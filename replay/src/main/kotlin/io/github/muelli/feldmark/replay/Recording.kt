// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.replay

/** What the client asked, and everything the Proxmark sent for it. */
class Exchange(val request: Frame) {
    private val _replies = mutableListOf<Frame>()
    val replies: List<Frame> get() = _replies

    internal val stops get() = request.command == BREAK_LOOP

    /** The Proxmark does not answer a stop, but ends the command before and answers that. */
    internal val answered get() = _replies.any { stops || it.command == request.command }

    internal fun add(reply: Frame) {
        _replies += reply
    }

    private companion object {
        const val BREAK_LOOP = 0x0118
    }
}

/** A session recorded by `scripts/record-replay.py`: `>` starts a request, `<` a reply, `#` a comment. */
class Recording(val exchanges: List<Exchange>) {

    companion object {
        /** Loads `recordings/<name>.txt` from the resources of this module. */
        fun load(name: String): Recording {
            val stream = checkNotNull(Recording::class.java.getResourceAsStream("/recordings/$name.txt")) { "No recording $name" }
            return parse(stream.bufferedReader().use { it.readText() })
        }

        /**
         * The client does not always wait for a reply before the next request, so the order of the lines
         * does not say what belongs together. The Proxmark works through its requests one by one: a reply
         * belongs to the oldest open request, unless it names the command of a later one. What comes after a stop
         * belongs to the stop, or the replay would end the command at its start.
         */
        fun parse(text: String): Recording {
            val exchanges = mutableListOf<Exchange>()
            var current = 0
            for (line in text.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }) {
                val direction = line.take(2)
                require(direction == "> " || direction == "< ") { "Not a line of a recording: ${line.take(20)}" }
                val frame = Frame(line.substring(2).hexToByteArray())
                when (direction) {
                    "> " -> exchanges += Exchange(frame)
                    "< " -> {
                        // Without a request it is a message from before the session.
                        if (exchanges.isEmpty()) continue
                        val named = (current..exchanges.lastIndex).firstOrNull {
                            exchanges[it].request.command == frame.command && !exchanges[it].answered
                        }
                        current = when {
                            exchanges.last().stops -> exchanges.lastIndex
                            named != null -> named
                            exchanges[current].answered && current < exchanges.lastIndex -> current + 1
                            else -> current
                        }
                        exchanges[current].add(frame)
                    }
                }
            }
            return Recording(exchanges)
        }
    }
}
