<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Privacy

Feldmark collects nothing and sends nothing to its developers. It has no analytics, no trackers and no crash reporter.

The app connects only to the Proxmark address that you enter, and it stores the last address. Its Android permissions:

- Network access: for that connection.
- Foreground service for a connected device, and changing the network state: they keep the connection alive while the screen is off. Android asks for the second one with this kind of service; the app does not change the network.
- Notifications: shows the connection with a Disconnect button. Optional.

It keeps a log on the phone, at most 10 MB per process, with the oldest entries deleted first. The log can hold card UIDs, keys and dumps. It is excluded from backups and device transfers, and it leaves the phone only when you export it. An export removes keys, dumps, UIDs and passwords unless you turn that off. Decimal card numbers and names stay, so check the file before you share it.

This document grows with each feature.
