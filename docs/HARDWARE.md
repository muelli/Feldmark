<!--
SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Tests with a real Proxmark 5

CI has no Proxmark. These steps need a PM5, a computer with the RRG client, and a phone with Android 12 or later.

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
8. Export the log (View log, Export) with redaction on.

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

## Recordings for the replay

They need the desktop client at the commit of `third_party/proxmark3`, because the replay compares what the client sends.

1. Start the recorder. It listens on this computer only.

   ```bash
   scripts/record-replay.py --device /dev/ttyACM0 --out hf-search-none.txt --note "client: 1a6737804" --note "card: none"
   ```
2. In a second terminal, run the same commands as the app: first `hw status`, then the one to record.

   ```bash
   LC_ALL=C client/proxmark3 -p tcp:127.0.0.1:18888 -c "hw status; hf search"
   ```
3. Check the recording: the replay must give the same output.

   ```bash
   ./gradlew :replay:run --args="$PWD/hf-search-none.txt"
   ```

The recorder writes the unique IDs of the Proxmark's chips as zeros. A recording still holds card numbers, keys and card contents. Record only cards that may become public.
