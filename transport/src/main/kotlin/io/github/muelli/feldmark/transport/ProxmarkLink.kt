// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.transport

import java.io.Closeable
import java.io.IOException

/** An open connection to a Proxmark that carries bytes in both directions. */
interface ProxmarkLink : Closeable {
    /** Waits for the next bytes. Null when the connection has ended. */
    fun read(): ByteArray?

    /** Waits until the connection has taken all [bytes]. */
    @Throws(IOException::class)
    fun write(bytes: ByteArray)
}

/** The Proxmark refused this phone, or the user entered a wrong passkey. */
class PairingException(message: String) : IOException(message)
