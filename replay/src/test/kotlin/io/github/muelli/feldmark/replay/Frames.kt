// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.replay

private fun short(value: Int) = "%02x%02x".format(value and 0xFF, value shr 8)

/** A frame from the client, in hex. */
fun request(command: Int, data: String = "") = "504d3361" + short(data.length / 2 or 0x8000) + short(command) + data + "6133"

/** A frame from the Proxmark, in hex. */
fun reply(command: Int, data: String = "") = "504d3362" + short(data.length / 2 or 0x8000) + "0000" + short(command) + data + "6233"
