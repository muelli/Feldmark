// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.pm3

/** What [Pm3Client] needs from the native side. Not thread-safe, except for [setAborting] and [breakLoop]. */
internal interface Native {
    fun interface Output {
        /** Text as the client prints it, in UTF-8. May come from another native thread. */
        fun onOutput(text: ByteArray)
    }

    fun interface Frames {
        /** Bytes that the client sent to the Proxmark, or got from it. Comes from the client's communication thread. */
        fun onFrame(sent: Boolean, bytes: ByteArray)
    }

    fun open(home: ByteArray, frames: Frames): Boolean
    fun run(command: ByteArray, output: Output): Int
    fun isConnected(): Boolean

    /** Lets the system notice when the other side of a network connection is gone. Returns the number of connections. */
    fun keepAlive(): Int
    fun close()

    /** While true, a running command sees a key press and ends, if it looks for one. */
    fun setAborting(aborting: Boolean)

    /** Asks the Proxmark itself to end what it does. It ignores this when it does nothing. */
    fun breakLoop()
}

/** The JNI functions in bridge.c. */
internal object NativeClient : Native {
    init {
        System.loadLibrary("feldmark_pm3")
    }

    external override fun open(home: ByteArray, frames: Native.Frames): Boolean
    external override fun run(command: ByteArray, output: Native.Output): Int
    external override fun isConnected(): Boolean
    external override fun keepAlive(): Int
    external override fun close()
    external override fun setAborting(aborting: Boolean)
    external override fun breakLoop()
}
