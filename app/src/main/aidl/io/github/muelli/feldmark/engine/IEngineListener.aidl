// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.engine;

/** Not oneway: the engine waits for the UI, so a flood of output cannot fill the binder buffer. */
interface IEngineListener {
    /** Result code of a connection that failed because the Proxmark refused this phone. */
    const int NOT_PAIRED = -1001;

    void onLine(long id, String line);
    void onFinished(long id, int code, boolean connected);
    /** The engine ends itself: the connection was lost, the user disconnected, or it was idle on battery. */
    void onShutdown(boolean lost);
}
