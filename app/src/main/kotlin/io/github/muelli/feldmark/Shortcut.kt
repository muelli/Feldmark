// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.content.Intent
import io.github.muelli.feldmark.parser.Family

/** What the shortcuts of the app icon open. Their intents are in `res/xml/shortcuts.xml`. */
enum class Shortcut {
    IDENTIFY, READER, NEWEST_CARD;

    companion object {
        private const val PREFIX = "io.github.muelli.feldmark.action."

        /** The cards that can get a key from a reader. */
        val READER_FAMILIES = setOf(Family.MIFARE_CLASSIC, Family.ICLASS)

        fun of(intent: Intent): Shortcut? = entries.firstOrNull { PREFIX + it.name == intent.action }
    }
}
