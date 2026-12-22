<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Architecture

The unchanged RRG client runs inside the app as a native library (libpm3) in its own process. Kotlin supplies the transports and the touch interface, and talks to the client only through commands and their output.

## Modules

| Module | Content | Status |
| --- | --- | --- |
| `:app` | Compose UI, view models, manual dependency injection, engine service | start screen with Wi-Fi connection, log viewer |
| `:log` | logging facade, rotating files, redaction, export; pure Kotlin | done |
| `:pm3native` | NDK build of libpm3, JNI bridge, one-thread command interface; Wi-Fi through the client's own `tcp:` | in the UI process until WP3 |
| `:transport` | BLE and USB links, local socket bridge | WP5 |
| `:parser` | client text output to typed results, pure Kotlin | WP7 |
| `:store` | card workspaces, dumps, dictionaries, engagement log, settings | WP8 |

A module arrives with the work package that fills it.

## Native client

- `pm3native/src/main/cpp/CMakeLists.txt` uses the client's own library build. bzip2 and lz4 come from submodules, so the build needs no network.
- The client keeps global state, so there is one `Pm3Client` per process and it runs everything on one thread with an 8 MB stack.
- It starts offline. `hw connect` then opens the port, so its output reaches the log. That command reports success even when the port did not open, so the bridge asks the session.
- The client's own log file is off. Its output goes to the app's log.
- Not included: Bluetooth in the client, Python, readline, and the image library. Lua is included.

## Logging

- `Log` is the only way to log. Messages are lambdas, so a message below the level is never built. Transports use `Log.frame` for hex dumps.
- Each process writes its own files (`ui-000001.log`, `engine-000001.log`, five files of 2 MB each) in the app's no-backup folder. The viewer merges them by time.
- Debug builds record TRACE, release builds INFO. A switch in the viewer changes it; the engine process reads the level when it starts.
- Logcat always gets the redacted text, because logcat ends up in Android bug reports. Only the app's own files are complete.
- `Redactor` removes hex runs of four bytes or more, frames, dump lines with their ASCII column, base64 blocks, and the values of key and password options. Decimal card numbers and names stay.
- The debug build has a dummy engine service in the `:engine` process. WP3 replaces it.

## Tests

- Host tests (`app/src/test`, `log/src/test`): JUnit and Robolectric, in `./gradlew build`.
- Emulator tests (`app/src/androidTest`): `scripts/emulator-test.sh` starts a clean emulator and keeps the complete logcat, so a failure can be read from the log alone.
- Repository rules (`scripts/tests`): commit hygiene and workflow rules.
