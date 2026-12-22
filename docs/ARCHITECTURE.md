<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Architecture

The unchanged RRG client runs inside the app as a native library (libpm3) in its own process. Kotlin supplies the transports and the touch interface, and talks to the client only through commands and their output.

## Modules

| Module | Content | Status |
| --- | --- | --- |
| `:app` | Compose UI, view models, manual dependency injection, engine service | start screen only |
| `:log` | logging facade | WP1 |
| `:pm3native` | NDK build of libpm3 and the JNI bridge | WP2 |
| `:transport` | BLE, USB and Wi-Fi links, local socket bridge | WP2 onwards |
| `:parser` | client text output to typed results, pure Kotlin | WP7 |
| `:store` | card workspaces, dumps, dictionaries, engagement log, settings | WP8 |

A module arrives with the work package that fills it.

## Tests

- Host tests (`app/src/test`): JUnit and Robolectric, in `./gradlew build`.
- Emulator tests (`app/src/androidTest`): `scripts/emulator-test.sh` starts a clean emulator and keeps the complete logcat, so a failure can be read from the log alone.
- Repository rules (`scripts/tests`): commit hygiene and workflow rules.
