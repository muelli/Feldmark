<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Privacy

Feldmark collects nothing and sends nothing to its developers. It has no analytics, no trackers and no crash reporter.

The app connects only to the Proxmark that you choose. It stores the last Wi-Fi address that you entered. Its Android permissions:

- Network access: for that connection.
- Foreground service for a connected device, and changing the network state: they keep the connection alive while the screen is off. Android asks for the second one with this kind of service; the app does not change the network.
- Nearby devices (Bluetooth): finds Proxmarks in range and connects to the one that you choose. Android asks when you search for the first time. The search looks only for the Proxmark service, and the app does not derive a location from it.
- USB: no permission in advance. Android asks before the app can use a Proxmark on the USB port.
- Notifications: shows the connection with a Disconnect button. Optional.

It keeps a log on the phone, at most 40 MB per process, with the oldest entries deleted first. The log can hold card UIDs, keys and dumps. It is excluded from backups and device transfers, and it leaves the phone only when you export it. An export removes keys, dumps, UIDs and passwords unless you turn that off. Decimal card numbers and names stay, so check the file before you share it.

Cards that you save, their notes, dumps and your key dictionaries stay in the app's own storage. They are not encrypted beyond Android's own encryption of the phone, and not in any backup: export what you want to keep. Uninstalling the app deletes them.

Keys that the Proxmark finds are saved with their card, unencrypted like the rest. Files that you make by typing client commands stay in the client's folder inside the app, until you open the saved card that they belong to.

This document grows with each feature.
