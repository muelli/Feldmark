<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Architecture

The unchanged RRG client runs inside the app as a native library (libpm3) in its own process. Kotlin supplies the transports and the touch interface, and talks to the client only through commands and their output.

## Modules

| Module | Content | Status |
| --- | --- | --- |
| `:app` | Compose UI, view models, manual dependency injection, engine service | start screen and log viewer |
| `:log` | logging facade, rotating files, redaction, export; pure Kotlin | done |
| `:pm3native` | NDK build of libpm3 and the JNI bridge | WP2 |
| `:transport` | BLE, USB and Wi-Fi links, local socket bridge | WP2 onwards |
| `:parser` | client text output to typed results, pure Kotlin | WP7 |
| `:store` | card workspaces, dumps, dictionaries, engagement log, settings | WP8 |

A module arrives with the work package that fills it.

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
