<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Tests with a real Proxmark 5

CI has no Proxmark. These steps need a PM5, a computer with the RRG client, and a phone with Android 12 or later.

The PM5 switches itself off as soon as its USB cable is pulled, unless `pm5 bwm unplug --off` is set. Pull it before a test, not during one, and switch the PM5 on again with its button.

From WP7 on, the output of commands, and the command line are under Terminal. From WP14 on, Disconnect, Set passkey and View log are under Device.

## WP2: `hw status` over Wi-Fi

1. Install the debug APK from the CI run (artefact `feldmark-debug-apk`).
2. Turn on the phone's hotspot.
3. Connect the PM5 to the computer over USB. In the RRG client, with your hotspot's name and password:

   ```
   pm5 bwm wifi on --ssid "My Hotspot" --pwd "my password"
   ```

   ```
   pm5 bwm wifi status
   ```

   The second command prints the PM5's IP address.

   Clients from before the `pm5` command group moved (for example v4.23346-1378) call these `hw bwm wifi --ssid "My Hotspot" --pwd "my password"` and `hw bwm wifi --status`.
4. Leave the client. The PM5 can stay on USB power.
5. In Feldmark, enter that address and tap Connect.
6. Expected: "Connected", and below it the output of `hw status`.
7. Then switch the PM5 off and tap Connect again. Expected: "Connection failed", and the app keeps running.
8. Turn the PM5 on, connect again, and wait until nothing runs. Switch the PM5 off. Expected: "Connection lost" within about 35 seconds. Then the same again, but leave it on and idle for 5 minutes. Expected: still "Connected".
9. Export the log (View log, Export) with redaction on.

On a Linux computer with the PM5 on USB, also record how it enumerates. The output can contain a serial number.

```bash
lsusb -v -d "$(lsusb | grep -i proxmark | grep -oE '[0-9a-f]{4}:[0-9a-f]{4}' | head -1)"
```

## WP3: stopping a long command

1. Connect as in WP2, with a MIFARE Classic card on the antenna.
2. Enter `hf mf autopwn` and tap Run. While it runs, tap Stop. Expected: the command ends within a few seconds, and the state is "Connected" again. If it is in the hardnested solver, Stop has no effect; tap Force stop, and the app connects again by itself.
3. Run `hw status`. Expected: it works.
4. Run `hf mf autopwn` again and turn the screen off for a minute. Expected: it goes on.
5. End the engine from the computer (debug build). Expected: the app stays open and connects again.

   ```bash
   adb shell run-as io.github.muelli.feldmark sh -c 'kill -9 $(pidof io.github.muelli.feldmark:engine)'
   ```
6. Tap Disconnect in the notification. Expected: "No Proxmark connected", and no engine process is left.

## WP5: Bluetooth

The PM5 needs its battery and wireless module, with Bluetooth on (it is by default).

1. In Feldmark, tap Search over Bluetooth, allow access to nearby devices, and tap the Proxmark. Expected: "Connected", and below it the output of `hw status`.
2. Expected: a warning that anyone nearby can use the Proxmark. If a computer has paired it before, the warning may be missing.
3. Run `hf search` with and without a card. Expected: a result, and no line with "Received packet frame".
4. Tap Set passkey, on the Scan or Device tab, enter 6 digits of your own, and tap Require passkey. Expected: "Saved on the Proxmark", and then the connection ends.
5. Search and connect again. Expected: Android asks for the passkey. First enter a wrong one: "The Proxmark refused this phone". Then connect again with the right one: "Connected", without the warning.
6. Disconnect and connect again. Expected: Android does not ask.
7. Switch the PM5 off while it is connected and idle. Expected: "Connection lost" within about 20 seconds.
8. Export the log with redaction on. To see the frames, turn on Record every detail before step 1.

To go back to open access, over USB with the desktop client: `pm5 bwm ble pairing --off`, and remove the Proxmark in Android's Bluetooth settings.

## WP6: USB

You need a USB-C cable for data, or an OTG adapter.

1. Close Feldmark. Connect the PM5 to the phone. Expected: Android offers to open Feldmark. Accept. Expected: "Connected", and below it the output of `hw status`.
2. Run `hf search` with and without a card, and `lf search`. Expected: a result, and no line with "Received packet frame".
3. If HF finds nothing over USB but the same card over Bluetooth or Wi-Fi, note the phone model: some phones give only about 100 mA. Try again with the PM5's battery or a Y-cable.
4. Run `hw tune`, or any long command, and tap Stop. Expected: it stops, and the next command works.
5. Pull the cable while nothing runs. Expected: "Connection lost" at once.
6. Connect the cable again, and decline Android's offer. Expected: Feldmark shows Connect over USB. Tap it. Android asks for access. Expected: "Connected".
7. Pull the cable during `hf search`. Expected: the command ends, then "Connection lost".
8. Export the log with redaction on.

## WP7: Identify

1. Connect. Put a card on the antenna and tap Identify. Expected: a result card with the type and the ID that the desktop client shows. Repeat with each of your test cards: MIFARE Classic, a magic card, NTAG or Ultralight, DESFire, ISO 15693, iCLASS, HID Prox, EM410x, T5577.
2. Tap Read all details on one. Expected: the output of the client under Commands.
3. Without a card. Expected: "No tag found".
4. Tap Stop during a search. Expected: "Stopped", and the next search works.
5. Export the log with redaction on.

Then record the output for the tests, on a computer with the desktop client at the commit of `third_party/proxmark3`. For each card, with a name of your choice:

```bash
scripts/make-golden.py --client client/proxmark3 --device /dev/ttyACM0 --card ntag215
```

It writes `*-real-ntag215.txt` files to `parser/src/test/resources/golden/`. They hold the ID of the card and become public, so use cards for which that is fine.

## WP8: Library

It needs a Proxmark only for the first step.

1. Scan a card and tap Save card. Enter a name, a location and notes. Go back, close the app, and open it again. Expected: the card is in the Library with everything.
2. Scan the same card again. Expected: "Open saved card".
3. Open the card and import a MIFARE Classic dump that the desktop client wrote, first the `.bin`, then the `.json`. Expected: both are in the list, and the keys are right. Export one, and compare it with the original.
4. Import a key dictionary in the Library. Expected: the number of its keys.

## WP9: MIFARE Classic

Use a card and a reader of your own, or ones that you may test.

1. Scan a MIFARE Classic card, save it, and tap Find keys and read card. Expected: the step and the number of known keys change while it runs, then "Card read, dump saved". Compare the keys and the exported dump with those of the desktop client.
2. Do it again. Expected: it ends within seconds, because it starts with the known keys.
3. Tap Read card with known keys. Expected: a second dump.
4. Put another MIFARE Classic card on the antenna and tap Find keys and read card. Expected: "This is a different card", and no change.
5. With a card that needs the nested or hardnested attack: turn the screen off for a minute, then on again. Expected: it goes on. Tap Stop. Expected: the keys so far are there. If you have such a card, let hardnested run to the end, and note the time and the phone model.
6. For the reader: delete the keys of the card first, or use a card whose keys you do not know. Tap Get keys from a reader and hold the antenna to the reader. Expected: a key appears after two or more attempts. Tap Stop.
7. Export the log with redaction on.

## WP10: edit, write and emulate

Use cards and readers of your own, or ones that you may test. Take a magic card that you can afford to lose.

1. Open a saved MIFARE Classic card, then open one of its dumps. Tap block 1, change it and tap Apply. Expected: the block shows its old contents below. Tap Save as new dump. Expected: a second dump, and the first one is unchanged.
2. Tap Write to card with a magic card on the antenna. Expected: a question with the ID and the magic type of that card. Tap Overwrite. Expected: "Card written". Scan the card: it has the ID of the dump. Compare a dump of it with the desktop client.
3. Do step 2 for each magic type that you have: Gen 1a, Gen 2 (CUID), Gen 3, Gen 4 GTU, USCUID. Note the type and the result.
4. Tap Write to card with an ordinary card of another ID. Expected: "This card cannot take another ID", and no change.
5. Change a data block in the dump of an ordinary card and write it back to that card. Expected: "63 of 63 blocks written" for a 1K card.
6. Tap Emulate card and hold the antenna to a reader that knows the card. Expected: it reacts as to the card. Tap Stop. Expected: the reader no longer sees a card.
7. Export the log with redaction on.

## WP11: other families

Do the parts that you have cards for. Use only cards, chips and readers that you may change or test. Each step starts from a card that you scanned and saved.

1. HID Prox or EM410x: put a T5577 on the antenna and tap Write to a T5577. Expected: a question that names what the chip holds. Tap Overwrite. Expected: "Card written". Try the chip on a reader that knows the badge.
2. Tap Emulate card and hold the antenna to that reader. Expected: it reacts as to the badge. Tap Stop.
3. Tap Erase a T5577 with the chip from step 1. Expected: "Chip erased". Then scan the chip, save it, and tap Read card. Expected: a dump, or "The chip could not be read reliably". In that case, send the log.
4. T5577 with a password, for example from a blue or white cloner: scan it. If the scan finds a badge only, open any saved T55xx card. Tap Find password and read chip. Expected: the question about the risk, then the password under Keys and a dump.
5. Write that dump to a second T5577. Expected: "Card written".
6. iCLASS legacy: tap Find key and read card. Expected: the key and a dump. Compare them with those of the desktop client.
7. Tap Write newest dump to a card with a blank iCLASS card. Expected: "Card written". Read the blank and compare blocks 6 and up.
8. iCLASS reader with a site key: tap Get key from a reader and hold the antenna to it. Expected: after less than a minute "The key of the reader's site is saved."
9. ISO 15693 or a ski pass: tap Read card. Expected: a dump. Then write it to a magic ISO 15693 card. Expected: "Card written", and a scan shows the number of the first card. Note the kind of the magic card. If the question says that the card takes an ID only once, that is meant: use a card that you can spare.
10. NTAG or Ultralight: tap Read card. Then write the dump to a magic card, and emulate it with a phone as the reader.
11. Export the log with redaction on.

## WP12: sniff and engagement log

You need your own cards and a reader that accepts them.

1. On the Sniff tab, choose MIFARE Classic and tap Start. Hold the Proxmark between card and reader, use the card three times, then tap Stop. Expected: messages of reader and card. If the client knows the key or can work it out, it is on top and some messages are decrypted.
2. Do the same with an NTAG or Ultralight and "Ultralight and other ISO 14443-A". A phone can be the reader.
3. iCLASS, then ISO 15693: tap Start and use the card. Expected: no Stop button. Press the button on the Proxmark. Expected: the messages appear. If the button does nothing, note that: the only way out is then to disconnect.
4. 125 kHz badge: hold Proxmark and badge to the reader, then tap Start. Expected: after a few seconds the badge, or "Nothing was recorded".
5. T5577 writer: put the Proxmark between a cloner and a chip, tap Start and write at once. Expected: the commands of the cloner, and its password if it uses one.
6. Tap Export for the desktop client. Load the file there with `trace load` and compare.
7. Library, Engagement log: expect an entry for everything above. Export as CSV with redaction on, and check that no key is in it.
8. Send back: the exported log, which of the steps failed, and the CSV if the card numbers in it may be shared.

## WP13: terminal

1. Connect and open the Terminal tab. Tap into the command line. Expected: only the bar, the line and Run stay above the keyboard.
2. Type `hf mf rd` and tap `rdbl`, then `--blk <dec>`, type `0` and tap Run with a MIFARE Classic on the antenna. Expected: the block, or an error of the client.
3. Drag the output upwards during `hw tune`. Expected: it stays where you put it. Scroll to the end: it follows again.
4. Long-press a line of the output. Expected: it can be selected and copied.
5. With a USB or Bluetooth keyboard: the arrow keys go through the history, Tab completes.

## WP14: device settings

1. Connect over Bluetooth and open the Device tab. Expected: after a few seconds battery, both firmware versions, name, pairing, Wi-Fi and idle time. Note everything that says "Not reported".
2. Turn on the phone's hotspot. Tap Join a network, and enter its name and password. Expected: within about 15 seconds "Connected with address". Compare the address with the one that the desktop client shows for `pm5 bwm wifi status`.
3. Tap Disconnect, then Connect. Expected: the address is already filled in, and the connection now uses Wi-Fi.
4. Tap Turn off Wi-Fi and confirm. Expected: the connection ends.
5. Over Bluetooth or USB, tap Change name, and enter "Field 1". Expected: the Proxmark restarts, and the search then shows the new name. If Android shows the old one, turn Bluetooth off and on.
6. Choose 5 min under "Switch off when idle on battery". Unplug the Proxmark, disconnect, and wait. Expected: it goes off after 5 minutes. Set it back to what it was.
7. Tap Forget paired devices. Expected: this phone must pair again. Without removing the Proxmark in Android's Bluetooth settings first, the connection may fail: note what the app says.
8. Export the log with redaction on. Check that neither the Wi-Fi password nor the passkey is in it.
9. Send back: the exported log, and the steps that failed.

## WP15: polish

1. Hold the app icon. Expected: the shortcuts Identify, Reader attack and Newest card. Try each, with and without a connection.
2. Identify a card, then search again without one. Expected: a different vibration for each.
3. Turn off "Colours of the wallpaper" on the Device tab. Expected: brown and orange colours. Turn on Android's dark theme and look again.
4. Set the phone to German. Go through all tabs, and note texts that are wrong, clumsy or cut off.
5. Turn on TalkBack and identify a card. Expected: it reads out the status when that changes, and every button has a name.
6. Send back: the notes.

## Recordings for the replay

They need the desktop client at the commit of `third_party/proxmark3`, because the replay compares what the client sends.

1. Start the recorder. It listens on this computer only.

   ```bash
   scripts/record-replay.py --device /dev/ttyACM0 --out hf-search-none.txt --note "client: 1a6737804" --note "card: none"
   ```
2. In a second terminal, run the same commands as the app: first `hw version` and `hw status`, then the one to record.

   ```bash
   LC_ALL=C client/proxmark3 -p tcp:127.0.0.1:18888 -c "hw version; hw status; hf search"
   ```
3. Check the recording: the replay must give the same output.

   ```bash
   ./gradlew :replay:run --args="$PWD/hf-search-none.txt"
   ```

The recorder writes the unique IDs of the Proxmark's chips as zeros. A recording still holds card numbers, keys and card contents. Record only cards that may become public.
