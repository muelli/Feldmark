// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.replay

import java.io.File

/** Plays a recording for the desktop client: `./gradlew :replay:run --args=recording.txt`. */
fun main(args: Array<String>) {
    val server = ReplayServer(Recording.parse(File(args.single()).readText()), port = 18888)
    println("proxmark3 -p tcp:${server.address}")
    Thread.currentThread().join()
}
