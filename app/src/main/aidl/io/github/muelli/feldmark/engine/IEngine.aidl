// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.engine;

import io.github.muelli.feldmark.engine.IEngineListener;

/** The engine process as the UI sees it. The caller chooses the ids, so output can never overtake its id. */
interface IEngine {
    int pid();
    /** The address of the connected Proxmark, or null. */
    @nullable String address();
    /** The id of the last command that has not finished, or 0. */
    long pending();
    /** Every listener hears about every command. */
    void addListener(IEngineListener listener);
    /** A host name or IPv4 address, `ble:` and a Bluetooth address, or `usb:`. */
    oneway void connect(long id, String address);
    oneway void execute(long id, String command);
    /** Asks the command to end. */
    oneway void abort(long id);
    /** Stops all commands, closes the connection and ends the process. */
    oneway void shutdown();
}
