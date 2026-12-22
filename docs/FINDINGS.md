<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Findings

Results for the assumptions in the build plan. Checked on 2026-12-22 in the source of RfidResearchGroup/proxmark3, at tag `v4.23346` (dc0110c29) and at master 1a6737804.

| Question | Result | Evidence |
| --- | --- | --- |
| Is the newest release tag usable for the app? | No. It has no `pm3_console_stream`, no `pm3_flash`, no `pm5` command group and no keyboard hook. Master has all four. | `client/include/pm3.h`, `client/src/cmdpm5.c`, `client/src/util.c` |
| How do long commands abort without stdin? | Partly answered. Master has `kbd_set_hook()`, and `kbd_enter_pressed()` asks that hook before it reads stdin. WP3 checks it with `hf mf autopwn`. | `client/src/util.c:57-70` |
| Do `hf iclass autopwn` and `hf iclass clone` exist? | No. Both are commented out in the command table, at the tag and on master. | `client/src/cmdhficlass.c` |
| Is usb-serial-for-android available from an allowed repository? | No. The project publishes on JitPack. Maven Central has only a repackage by a third party. | project README, Maven Central search |
| Does the client accept an abstract Unix socket? | Yes, as `socket:<name>`. | `client/src/uart/uart_posix.c` |
