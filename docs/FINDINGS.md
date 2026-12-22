<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Findings

Results for the assumptions in the build plan. Checked on 2026-12-22 in the source of RfidResearchGroup/proxmark3, at tag `v4.23346` (dc0110c29) and at master 1a6737804.

| Question | Result | Evidence |
| --- | --- | --- |
| Is the newest release tag usable for the app? | No. It has no `pm3_console_stream`, no `pm3_flash`, no `pm5` command group and no keyboard hook. Master has all four. | `client/include/pm3.h`, `client/src/cmdpm5.c`, `client/src/util.c` |
| How do long commands abort without stdin? | Through `kbd_set_hook()`, without a patch. `kbd_enter_pressed()` asks the hook first, and `autopwn` calls it between and inside its attacks. The hardnested solver never calls it, so the app can also end the engine process. | `client/src/util.c`, `client/src/mifare/mifarehost.c`, `EngineTest`; a real `hf mf autopwn` is still to be tested |
| Do `hf iclass autopwn` and `hf iclass clone` exist? | No. Both are commented out in the command table, at the tag and on master. | `client/src/cmdhficlass.c` |
| Is usb-serial-for-android available from an allowed repository? | No. The project publishes on JitPack. Maven Central has only a repackage by a third party. | project README, Maven Central search |
| Does the client accept an abstract Unix socket? | Yes, as `socket:<name>`. | `client/src/uart/uart_posix.c` |
| Can the client build without network access? | Yes. Its build downloads bzip2 and lz4 only when a toolchain file is set. `:pm3native` sets up the compiler first and hides that variable. | `client/experimental_lib/CMakeLists.txt` |
| Is the native library reproducible? | Yes, two arm64 builds in folders with different paths are identical, once the version file no longer holds the build time. | `tools/mkversion.sh`, `docs/REPRODUCIBLE.md` |
| Does `hw connect` report a failed connection? | No. It returns success when the port cannot be opened. The app asks the session instead. | `client/src/cmdhw.c`, `CmdConnect` |
| Does the PM5 enumerate as CDC-ACM? | Yes: `9ac4:4b8f`, USB full speed. Interface 0 is CDC ACM with an interrupt endpoint (0x82); interface 1 is CDC data with bulk 0x01 out and 0x81 in, 64 bytes each. | `lsusb -v` of a PM5 with firmware v4.23346-1378 |
| Can other apps reach the abstract local socket? | Not if they are normal apps: SELinux lets a process connect only to one of the same level, and each app has its own. The check of the user id covers the rest. | AOSP `system/sepolicy/private/mls`, `connectto` for `unix_stream_socket` |
| Can the client use the local socket for BLE as it is? | Not directly. After the first contact it allows 20 ms between the bytes of a reply, as for USB. The app passes on whole replies. | `client/src/comms.c` (`uart_receive_rest`), `UART_USB_CLIENT_RX_TIMEOUT_MS`, `BridgeTest` |
| Can the app find a PM5 whose name was changed? | Expected: the client for macOS searches for the service `AE86` without a name. Still to be tested on a phone. | `client/src/uart/ble_macos.m` |
| Does the PM5 need DTR or a line speed on USB? | No. Its firmware has no code for them. The app sets both as a computer does. | `common_arm/usb/usb_cdc_at32.c` |
| Does a reply of exactly n * 64 bytes end on USB? | Yes, the pinned firmware adds an empty packet. The app reads single packets, so it does not depend on that. | `usb_write` in `common_arm/usb/usb_cdc_at32.c` |
| Are the client's requests the same in every run, so that a recording can be replayed? | For searches, yes: three runs of `hf search` and `lf search` against the same replies sent identical requests, and a replay gives identical output. MIFARE attacks are still open: `cmdhfmfhard.c` seeds `rand()` with the time, but only in its simulation. The replay falls back to the command if data differs. | `ReplayServer`, `client/src/cmdhfmfhard.c` |
| Can a failed reply crash the client? | Yes. `lf search` divides by zero when the device does not report its LF settings (`bits_per_sample` stays 0). The engine process ends, the app does not. | `client/src/cmdlf.c`, `lf_read_internal` |
| Does the number format of the client depend on the computer? | Yes. The desktop client printed `23,60 V` in `hw tune` on a computer that uses decimal commas. Recordings for tests need `LC_ALL=C`. | output of `hw tune`; `client/src/proxmark3.c` calls `setlocale(LC_ALL, "")` |
| Does `hf mf ginfo` tell the generation of a magic card? | No. It reads the settings of a Gen 4 GTU card only. `hf search` already prints the generation, so the app runs `ginfo` only after "Gen 4 GTU". | `CmdHF14AGen4Info` in `client/src/cmdhfmf.c`, `detect_mf_magic` in `client/src/mifare/mifarehost.c` |
| Does the output of a search say whether it ran to its end? | `hf search`: yes, a tag or "No known/supported 13.56 MHz tags found". `lf search` on a Proxmark without a tag ends only with the hint to try `hf search`. | golden files, `CmdLFfind` in `client/src/cmdlf.c` |
| Where does the client look for a dictionary given by name? | Among other places in `.proxmark3/dictionaries` in its home folder, which the app sets. A full path works too. | `searchFinalFile` in `client/src/fileutils.c`, `pm3native/src/main/cpp/bridge.c`, `EngineTest` |
| Where are the keys in a MIFARE Classic dump? | In the last block of each sector, key A first and key B at byte 10. The client's `.json` has the same blocks as `.bin`. | `prepareJSON`, case `jsfMfc_v2`, in `client/src/fileutils.c` |
| Does `hf mf autopwn` name each key it finds? | One line per key only if the dictionary did not have all of them. Otherwise only the table at the end has them. The app reads both. | `CmdHF14AMfAutoPWN` in `client/src/cmdhfmf.c`, golden files |
| Do the client's key files and dumps say which keys are unknown? | No. An unknown key is written as `FFFFFFFFFFFF`, which is also a common real key. | `createMfcKeyDump` in `client/src/fileutils.c` |
| Does `hf mf sim -x` go on after the first key? | Only with `-e`. It then puts each found key into the imitated card. For the large sectors of a 4K card it writes to the wrong block, so such a key is shown again and again. | `readerAttack` in `client/src/cmdhfmf.c`: `(sector * 4) + 3` |
| Do the nested attack and the reader attack work without hardware? | Yes, against a simulated card and reader with the real cipher. The client worked out all hidden keys. Real cards, darkside and hardnested are still to be tested. | `scripts/simulate-card.py`, recording `classic-keys` |
| Why does `hf mf sim` never send the same request twice? | The client does not clear the request. After a UID of 4 bytes, 6 bytes of random memory follow. The device ignores them, but the replay can match only the command. | `CmdHF14AMfSim` in `client/src/cmdhfmf.c`: `mf_sim_t payload;` |
| Does the Proxmark stop to emulate a MIFARE Classic when the client stops? | No. Without the reader attack, the client sends nothing, so the emulation goes on until the next command. The app sends `hw ping`. | `CmdHF14AMfSim` in `client/src/cmdhfmf.c`; `data_available` in `armsrc/mifaresim.c` |
| Can `hf mf cload` write a USCUID card? | Probably, as the wake-up is the same as for Gen 1a, or the one of `--gdm`. Not tested. [I] | `detect_mf_magic` in `client/src/mifare/mifarehost.c`, `CmdHF14AMfCLoad` |
| Which magic cards can the app not write? | Gen 1b, super cards, and USCUID that answers only to magic authentication or is a ZUID. | `WriteMethod` in `:parser` |
| Is Gen 2 always recognised? | No. The search tries only the key `FFFFFFFFFFFF`. A Gen 2 card with other keys looks ordinary, and can then only take a dump with its current ID. | `detect_mf_magic(true, MF_KEY_B, 0xFFFFFFFFFFFF)` in `client/src/cmdhf14a.c` |
| Is the client's text for access condition 0 of the key block right? | No. `hf mf acl` says "read A by A", but nobody can read key A. It should say "write A by A". | `MFAccessConditionsTrailer` in `client/src/mifare/mifare4.c`; from memory of the MF1S50 data sheet [I] |
| How does the app read a key from an iCLASS without `hf iclass autopwn`? | `hf iclass chk` with the client's two dictionaries: the ordinary keys, and the site keys with `--elite`. | `CmdHFiClassCheckKeys` in `client/src/cmdhficlass.c` |
| Which form of the key from `hf iclass loclass` do the other commands take? | The one after "iCLASS format". The client's own example gives 5B7C62C491C11B39, which is also in its dictionary of site keys. | `client/resources/iclass_dump.bin`, `client/dictionaries/iclass_elite_keys.dic`, golden file `hf-iclass-loclass` |
| Can the client send back every 125 kHz tag that it finds? | Not FDX-B and NexWatch from what the search prints, nor kinds without a clone command. The app offers no buttons for them. | `Badge` in `:parser` |
| Does the client say whether a clone to a T5577 worked? | It cannot. The chip does not answer a write, and the client prints "Done!" even after "Cloning ( fail )". | `clone_t55xx_tag` in `client/src/cmdlft55xx.c`, output against the simulator |
| Does `lf t55xx dump` of an erased chip show its contents? | Not always. Against the simulator, all bits came as their opposite, although `lf t55xx detect` was right. The app compares block 0 of both and does not save such a dump. Whether a real chip does the same is open. [U] | `scripts/simulate-card.py none --low t5577` |
| Can trying passwords harm a T5577? | Yes, one without a password may take it for a write. | help text of `lf t55xx chk` |
| Which magic ISO 15693 cards are there? | The client knows three kinds, and `hf 15 csetuid` has an option for each. For Gen1 and V3, the firmware first checks that the card is one. V2 has no such check, so the app tries it last. | `CmdHF15CSetUID` in `client/src/cmdhf15.c` |
| Can the client save an ISO 15693 card as `.bin`? | No, only as `.json`. It says "Dump incomplete" and saves nothing if a block cannot be read. | `CmdHF15Dump` in `client/src/cmdhf15.c` |
| Does an emulated badge, iCLASS, ISO 15693 card or NTAG end with Stop? | Yes, the client tells the device to stop. Only MIFARE Classic needs `hw ping`. | `WaitForSimulation` and `StopSimulation` in `client/src/comms.c` |
