// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.pm3

/** The JNI functions in bridge.c. Not thread-safe: only [Pm3Client] calls them, on its one thread. */
internal object NativeClient {
    fun interface Output {
        /** Text as the client prints it, in UTF-8. May come from another native thread. */
        fun onOutput(text: ByteArray)
    }

    init {
        System.loadLibrary("feldmark_pm3")
    }

    external fun open(home: ByteArray): Boolean
    external fun run(command: ByteArray, output: Output): Int
    external fun isConnected(): Boolean
}
