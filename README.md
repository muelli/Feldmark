<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Feldmark

Use a Proxmark 5 from your Android phone, over Bluetooth, Wi-Fi, or USB. Tap instead of typing commands.

<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="24%" alt="Two cards found with one tap">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="24%" alt="A saved card with its dump and keys">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="24%" alt="What a card and its reader say to each other">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/7.png" width="24%" alt="The library of saved cards, in dark mode">

- **Identify** a card or tag with one tap, on 13.56 MHz and 125 kHz.
- **Find the keys** of a MIFARE Classic, from the card or from its reader.
- **Read, write, and emulate** MIFARE Classic, Ultralight, NTAG, iCLASS, ISO 15693, and common 125 kHz badges.
- **Listen** to a card and its reader.
- **Keep** cards, dumps, notes, and keys on the phone, with a log of everything you did.
- **Type** any command of the Proxmark client in the terminal.

No account, no trackers, no Google Play Services. The app connects only to your Proxmark, see [privacy](docs/PRIVACY.md).

## Install

You need Android 12 or later, and a Proxmark 5.

1. With [F-Droid](https://f-droid.org) on the phone, open [this link](https://muelli.github.io/Feldmark/fdroid/repo?fingerprint=7DD9D48F88295F37E667AE50A176BDF0F76A55FB78E7BE17083F38F2A4F14E46) to add the repository.
2. Install Feldmark from there. Versions that end in `-rc` are test builds, and F-Droid does not install these on its own.

**Write only to cards that you can spare.** Only MIFARE Classic has been tested with real cards so far; the rest has run against simulated ones. See the [changelog](CHANGELOG.md).

## Help

Report problems as an [issue](https://github.com/muelli/Feldmark/issues), and security problems [in private](SECURITY.md). To build or change the app, see [contributing](CONTRIBUTING.md) and [development](docs/DEVELOPMENT.md).

For authorised security testing and your own cards. Unofficial; not affiliated with the Proxmark or RRG projects.

Licence: AGPL-3.0-or-later. The app includes the RRG client and [other free software](REFERENCES.md).
