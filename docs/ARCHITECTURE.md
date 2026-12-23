<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Architecture

The unchanged RRG client runs inside the app as a native library (libpm3) in its own process. Kotlin supplies the transports and the touch interface, and talks to the client only through commands and their output.

## Modules

| Module | Content | Status |
| --- | --- | --- |
| `:app` | Compose UI, view models, manual dependency injection, engine service | connection, Identify with result cards, library, sniff, terminal, engine, log viewer |
| `:log` | logging facade, rotating files, redaction, export; pure Kotlin | done |
| `:pm3native` | NDK build of libpm3, JNI bridge, one-thread command interface; Wi-Fi through the client's own `tcp:` | done |
| `:replay` | a recorded Proxmark on a local TCP port, for tests only; pure Kotlin | done |
| `:transport` | search and link over BLE, link over USB, local socket bridge | done |
| `:parser` | client text output to typed results, pure Kotlin | searches, work on cards, recorded sniffs, list of commands |
| `:store` | cards, dumps, key dictionaries and the engagement log as plain files, pure Kotlin | done |

A module arrives with the work package that fills it.

## Bluetooth

- The PM5's wireless module offers one characteristic (`AE88` in service `AE86`) for both directions. `BleLink` uses it with the largest MTU and writes without response, one at a time.
- The link lives in the engine process, so it survives the UI.
- The client opens it as `socket:<name>`, an abstract local socket. `SocketBridge` picks a random 128-bit name, accepts one connection of the app's own user, and then stops listening.
- The client takes that socket for a USB port and drops a reply that pauses for more than 20 ms. BLE delivers a reply in pieces, so `FrameAssembler` passes on whole replies only.
- If the Proxmark requires pairing, the first subscription makes Android ask for the passkey. A refusal is reported apart from other failures.

## USB

- The PM5 is a standard serial device (CDC-ACM), so `:transport` talks to it with Android's USB host API. usb-serial-for-android is not in an allowed repository.
- `UsbLink` runs in the engine process behind the same `SocketBridge` as BLE. The USB permission counts for both processes.
- 16 requests of one packet each wait for data. So a reply never waits in a half full buffer, and the Proxmark can send while the app handles a packet.
- Android offers Feldmark when a Proxmark is plugged in. If the user accepts, the app connects.

## Identify

- One tap runs `hf search`, then one more command for tags that tell more without a key (`hf 15 info`, `hf iclass info`, and `hf mf ginfo` for Gen 4 GTU cards), then `lf search`. Nothing writes to a card. For legacy cards, `hf iclass info` tries the keys that the client knows.
- `ClientOutput` turns the text into `Tag`s. A search counts as complete only if the client said how it ended. Otherwise the app does not claim that there is no card.
- The golden files in `parser/src/test/resources/golden/` are output of the pinned client. `scripts/make-golden.py` writes them: low frequency from captures of real cards in the client's repository, the rest from `scripts/simulate-card.py`, which answers the client like a Proxmark with a card. A test fails if they come from another commit, so a client update must write them again.

## Library

- A card is a folder in `files/cards/` with `card.txt`, `notes.txt` and `dumps/`. Its name comes from the tag's family and number, so the same tag opens the same card. Own dictionaries are in `files/dictionaries/`.
- Nothing is saved without a tap on Save card. Dumps and dictionaries are never replaced; a second file of the same name gets a number.
- The known keys of a MIFARE Classic card are in `keys.txt` in its folder. An imported dump (`.bin`, `.mfd`, `.eml` or `.json` of the client) adds its keys. `tried.txt` lists the dictionary keys that a search has tried on every sector, so that the next one leaves them out. A search counts only if both rounds were complete and the card always answered. The first round alone leaves out most sectors.
- The client's own dictionaries are assets, taken from the submodule without the 28 MB of extra word lists. The engine copies them to where the client looks for them, once after each installation.
- Import and export go through Android's file dialog. The app asks for no storage permission.

## Work on a card

- `CardWork` belongs to the app and not to a screen. It runs `hf mf autopwn`, `hf mf dump` or `hf mf sim -x`, reads each line of the output, and saves each key at once.
- Before it reads a card, it compares the ID on the antenna with the saved card. Keys of another card would end up in the wrong folder.
- autopwn gets one dictionary: the known keys of the card, the user's own dictionaries, and the client's. So a second run is quick, and keys from a reader help with the card.
- The client's own list of 255 keys fills seven Bluetooth packets. If one gets lost, the Proxmark drops the list without a word, and the client waits for 24 minutes. `keys.c` sends 38 keys at a time, which fit into one packet. Without an answer for 15 s, `repeat.c` ends the list and sends it again. It also repeats a lost request for nonces, at which the hardnested attack would end. After 20 s without progress in the search, the app says so.
- The Proxmark names the keys it found only at the end of a round. After a stop, `keys.c` asks for them, or they would be lost.
- For a reader, the Proxmark gets the card's contents with the known keys. Unknown keys are zeros, so a login fails and its key can be worked out.
- The client writes its files to its own folder. The app moves dumps to the card and deletes the rest, because key files are secret. This also happens when a card is opened, for work that outlived the UI.

## Other families

- `CardWork` gives the work to a `FamilyWork`: `BadgeWork` and `T55xxWork` for 125 kHz, `IclassWork`, `Iso15693Work` and `UltralightWork` for 13.56 MHz. `WorkRunner` runs all of them, one at a time.
- A badge is only a number, so a copy needs no dump. `Badge` in `:parser` turns what the search printed into the clone and sim commands. `card.txt` keeps the format, the facility code, the card number and the raw data for that.
- Before a write, the app asks with the name of what is on the antenna, and looks again after the answer. A T5577 has no number of its own, so the app can only compare what it holds.
- After a write, the app reads again: the badge, all of page 0 of a T5577, or the card's number. For an iCLASS it takes the client's word.
- `key.txt` holds the one key of an iCLASS or the password of a T5577. The client tries keys of the user's dictionaries first, then its own.
- A question comes before the app tries passwords on a T5577, because that can write to a chip without one. Before that, it checks that the chip does not answer without a password.
- iCLASS and the Ultralight family are saved as the client's `.bin`, ISO 15693 as `.json`, as the client knows nothing else for it. The newest dump is the one that is written or emulated.
- An ISO 15693 card first gets the new number. If it does not take it, the app does not touch the contents. It never makes the number of a magic card final.

## Edit, write and emulate

- `ClassicImage` holds the contents of a MIFARE Classic for the editor. It computes the check byte of a new 4-byte ID, and decodes the access bits. This is the one place where the app knows the card format itself: the editor has to work without a Proxmark.
- The editor never changes a dump file. Changes become a new file, or go to a card without being saved.
- Writing starts with `hf search`. The magic type it names picks the command (`WriteMethod`):

| Magic type | Command |
|---|---|
| Gen 1a, USCUID with the Gen 1 wake-up | `hf mf cload` |
| USCUID with the Gen 4 wake-up | `hf mf cload --gdm` |
| Gen 4 GTU, with the factory password | `hf mf gload` |
| Gen 3 | `hf mf gen3blk`, then `hf mf restore` |
| Gen 2, write once | `hf mf restore` |
| None, but the card has the ID of the dump | `hf mf restore`, without block 0 |

- `hf mf restore` logs in with the saved keys of the card on the antenna, or with `FFFFFFFFFFFF`.
- The user confirms the ID and type of the card. Then the app checks the ID again before it writes, and reads the new ID afterwards.
- A wrong check byte or invalid access bits stop writing and emulation: both can make a card useless.

## Sniff

- `SniffViewModel` runs the command that listens, then the one that lists the record. `SniffOutput` turns the list into messages, keys and T5577 commands.
- The session keeps the last 2000 lines only, so the view model collects the lines itself.
- For ISO 14443-A, Stop ends the sniff. For iCLASS and ISO 15693, only the button on the Proxmark does, so the app shows no Stop button and says so. The sniffs at 125 kHz end on their own.
- The record itself comes from `trace save` and can be exported for the desktop client.

## Terminal

- The console is part of `EngineState`: the last 2000 lines of all commands, each after a line with the command. The buttons of the app run commands too, so their commands can be learned there.
- `CommandTree` completes commands and options from `commands.txt`. `scripts/make-commands.py` writes that file from the help of the pinned client, and a test fails if the commit differs.
- The bar above the command line shows snippets while the line is empty, and completions otherwise.
- History (200 commands) and snippets are plain files in the app's folder. They can hold keys, are never exported, and are not in a backup.
- The console, the history and the engagement log are separate: clearing one leaves the others.

## Device settings

- `DeviceViewModel` asks for battery, firmware and the settings of the wireless module once in each connection, when the Device tab opens. `DeviceOutput` reads the answers and builds the commands.
- The settings are on the Proxmark, not in the app. What an older firmware or module does not answer is shown as "Not reported".
- The client has no escapes for quotes. A network name or password that it would misread cannot be entered.
- A Wi-Fi password goes to the Proxmark as part of a command, so it is in the console, the log and the engagement log on this phone. Exports leave it out unless the user chooses otherwise.
- After joining a network, the new address is filled in as the Wi-Fi address to connect to.
- The switch for the log level is the same as in the log viewer. The engine process takes a new level when it next starts.

## Look and feel

- **Shortcuts** of the app icon are in `res/xml/shortcuts.xml` and `Shortcut`. Identify starts at once if a Proxmark is connected. The reader shortcut opens the newest MIFARE Classic or iCLASS card, and starts nothing.
- **Haptics**: the `feel` functions decide from two states whether there is good or bad news. `FeelChange` then vibrates.
- **Colours** come from the wallpaper, or from the palette of the app (`Appearance`).
- **Wide windows** have the tabs at the side instead of at the bottom.
- **Accessibility**: `ScreenshotTest` checks on every tab that each control has a name and is at least 48 dp high. Buttons that show only a symbol are a `SymbolButton`, which has a tooltip.
- **Right-to-left** layout is off. It would show the bytes of a card in the wrong order.
- **Languages**: English in `values/`, German in `values-de/`. Lint fails if a string lacks its translation.

## Store screenshots

`ScreenshotTest` draws the tabs with invented contents, on the JVM. `scripts/store-screenshots.sh` copies the pictures for the stores to `fastlane/`. The workflow [`screenshots.yml`](../.github/workflows/screenshots.yml) does both on a branch and commits the result.

## Engagement log

- `EngagementLog` appends one line per entry to `files/engagement.log`: time, action, saved card, card on the antenna, command, result and duration.
- `EngineSession.onEnd` reports every command that ends. A `Deed` in the coroutine context says which action and card it belongs to. A command without one was typed.
- `WorkRunner`, `IdentifyViewModel` and `SniffViewModel` add an entry for the outcome of the whole action.
- An export is CSV or JSON. It leaves out keys and card contents unless the user chooses otherwise. Card numbers stay, as the log would be of no use without them.
- A command that was running when Android ended the UI is missing in the log.

## Replayed Proxmark

- `scripts/record-replay.py` sits between the desktop client and a Proxmark and writes every frame to a text file, one per line. Recordings are in `replay/src/main/resources/recordings/<client commit>/`.
- `ReplayServer` plays a recording on 127.0.0.1, and the app connects to it as to a Proxmark in the Wi-Fi. The client, the engine process and the UI are the real ones.
- The client does not always wait for a reply before its next request, so replies are assigned by command, not by their place in the file.
- What the Proxmark sent after a stop belongs to the stop, so a recorded sniff lasts until the user ends it.
- A request gets the replies of the next identical one, else of the next one with the same command. Tests check `similar` and `unknown` to see that the client still sends what was recorded.
- Only test code depends on `:replay`, so no recording reaches an APK that users install.

## Native client

- `pm3native/src/main/cpp/CMakeLists.txt` uses the client's own library build. bzip2 and lz4 come from submodules, so the build needs no network.
- The client keeps global state, so there is one `Pm3Client` per process and it runs everything on one thread with an 8 MB stack.
- `Execution.abort()` answers the client's own question for a key press (`kbd_set_hook`), so a long command ends the way it does in a terminal. A stop belongs to one command and never hits the next.
- It starts offline. `hw connect` then opens the port, so its output reaches the log. That command reports success even when the port did not open, so the bridge asks the session.
- The client's own log file is off. Its output goes to the app's log.
- Not included: Bluetooth in the client, Python, readline, and the image library. Lua is included.

## Engine

- `EngineService` runs the client in the `:engine` process. A crash there leaves the UI running.
- The UI talks to it through `IEngine.aidl`. Output calls wait for the UI, so a flood of lines cannot fill the binder buffer.
- `EngineSession` holds the UI's state. If the engine dies while a Proxmark is connected, it starts a new one and connects once more. It never repeats a command.
- Stop asks the command to end. A second tap (Force stop) ends the engine process, because some parts of the client, such as the hardnested solver, never look for a key press.
- The service is in the foreground only while connecting or connected. It ends its process on disconnect, when the Proxmark is gone, and after 10 minutes without a command on battery. The next connection starts a new process, so no global state of the client is left over.
- While no command runs, the service asks the client every 2 seconds whether the link is still there. That sends nothing to the Proxmark, because any command would end a sniff or an emulation. For Wi-Fi, TCP keepalive finds a Proxmark that vanished without a goodbye, after about 30 seconds.

## Logging

- `Log` is the only way to log. Messages are lambdas, so a message below the level is never built. Transports use `Log.frame` for hex dumps. Over Wi-Fi, the client itself is the transport, so `frames.c` hands over what it sends and gets.
- Each process writes its own files (`ui-000001.log`, `engine-000001.log`, 20 files of 2 MB each, more than an hour of constant use at TRACE) in the app's no-backup folder. The viewer merges them by time.
- Debug builds record TRACE, release builds INFO. A switch in the viewer changes it; the engine process reads the level when it starts.
- Logcat always gets the redacted text, because logcat ends up in Android bug reports. Only the app's own files are complete.
- `Redactor` removes hex runs of four bytes or more, frames, dump lines with their ASCII column, base64 blocks, and the values of key and password options. Decimal card numbers and names stay.

## Tests

- Host tests (`app/src/test`, `log/src/test`): JUnit and Robolectric, in `./gradlew build`.
- Emulator tests (`app/src/androidTest`): `scripts/emulator-test.sh` starts a clean emulator and keeps the complete logcat, so a failure can be read from the log alone.
- Repository rules (`scripts/tests`): commit hygiene and workflow rules.
