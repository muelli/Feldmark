<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Changelog

All notable changes to Feldmark are documented here, following [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Release notes shown in F-Droid live in `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`.

## [Unreleased]

### Fixed
- The dump editor opens in full view for a block at the lower edge of the screen.
- Identify no longer shows an Indala badge that the client itself doubts.

## [131] - 2027-01-02

Replaces version 117.

### Changed
- The dump editor says that a tap on a block changes it. Undo is next to the changed block.

### Fixed
- The app no longer crashes at every start. Version 117 and the test version 126 do.
- The keyboard no longer hides Apply in the dump editor.
- "Card written" goes away when you change the dump.

## [117] - 2027-01-02

First release. Tested with a real Proxmark 5: the connections, and MIFARE Classic cards, with finding keys, reading, writing to a Gen 1a magic card, and emulating. Everything else has run only against simulated cards.

### Known problems
- This version crashes at every start. Use a newer one.
- An emulated MIFARE Classic sends zeros for a block that the reader's key may not read. A real card refuses, so the reader would try the other key. This is in the firmware of the Proxmark.

### Added
- Project skeleton: an empty app with a Material 3 Expressive theme, CI, emulator tests, reproducible-build check, and the release and F-Droid workflows.
- Log viewer with level filter, search and export. Exports leave out keys and dumps unless you choose otherwise.
- Identify: one tap searches at 13.56 MHz and 125 kHz, and shows a card for each tag with its type, ID and details.
- Library: save cards with a name, location and notes, and keep their dumps. Import and export of dumps and key dictionaries. It also works without a Proxmark.
- MIFARE Classic: edit a dump block by block, with the check byte of the ID, the meaning of the access bits, and the changes against the file. Write it to a magic card or back to its own card, or emulate it.
- MIFARE Classic: find the keys of a saved card and read it, with progress and a Stop button. Get keys from a reader by imitating the card. Every key is saved as soon as it is known.
- 125 kHz badges (HID Prox, EM410x, AWID, Indala, ioProx, KERI, Paradox, Gallagher, Pyramid, Securakey, PAC, Idteck, Viking): write them to a T5577, or emulate them. Erase a T5577.
- T5577: read the whole chip, find its password, write a dump and read it back.
- iCLASS legacy: find the key and read the card, get the site key from a reader, write a dump to another card, or emulate it.
- ISO 15693, for example ski passes, and MIFARE Ultralight and NTAG: read, write to a magic card, or emulate.
- Sniff: listen to a reader and a card (MIFARE Classic, other ISO 14443-A, iCLASS, ISO 15693, 125 kHz badges) or to a T5577 writer. The app shows the messages, and the keys and passwords found in them.
- Terminal: the output of all commands, a history that can be searched, completion of the client's commands and options, and a bar of snippets that you can change.
- Engagement log: every command and its result with time and card. Export as CSV or JSON, without keys unless you choose otherwise.
- Connection to a Proxmark 5 over Wi-Fi. The start screen shows the output of `hw status`.
- Connection to a Proxmark 5 over USB. Android offers Feldmark when a Proxmark is plugged in.
- Connection to a Proxmark 5 over Bluetooth, with a search, pairing, and a way to set the passkey. The app warns if anyone nearby could use the Proxmark.
- The Proxmark client runs in its own process, so a crash does not end the app. Commands can be typed, and stopped while they run.
- Device settings: battery, firmware, passkey, paired devices, name, Wi-Fi network, and when the Proxmark switches off.
- German. Shortcuts on the app icon, vibration for good and bad news, tabs at the side on wide screens, and a choice of colours.
- A warning when the battery of the Proxmark is nearly empty, or too hot while it charges.
- The app says when the firmware of the Proxmark is older than it expects, or another one.

### Fixed
- Magic ISO 15693 cards of the kind V3, often sold as SLIX2: writing a dump before the card was finalised would have broken it for good. The app now finalises it first, and says that its ID cannot change after that.
- ISO 15693 cards that are too small for a dump are not written. Before, the app wrote what fitted, and said "Card written".
- The hardnested attack on cards with a good random number generator. The app lacked the tables that it needs, and over Wi-Fi and Bluetooth, the client did not wait long enough for the Proxmark.
- The search for keys says when the card does not answer. Before, it tried all keys in vain without a word.
- Stop also works while the Proxmark cannot reach the card. Before, a search for keys then went on until you forced it to stop.
- Stop ends the whole search for keys. Before, it only ended the current step, and the next attack started.
- A MIFARE Classic that was read only in part is no longer called read.
- A second search for the keys of a MIFARE Classic leaves out the keys that the first one tried. Delete the keys of the card to try all again.
- Long work shows its time, and the search with known keys shows how many it has tried.
- While another command runs, a saved card says so and offers to stop it. Its buttons were grey without a reason.
- The log keeps more than an hour of constant use instead of 20 minutes.
- The log has the tabs, buttons, forms, and questions too.
- The app notices within about 30 seconds that a Proxmark in the Wi-Fi is gone, even while no command runs.
- Short IPv4 addresses such as `127.1` work.
