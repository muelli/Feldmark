# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
# bridge.c looks these methods up by name.
-keep interface io.github.muelli.feldmark.pm3.Native$Output { void onOutput(byte[]); }
-keep interface io.github.muelli.feldmark.pm3.Native$Frames { void onFrame(boolean, byte[]); }
