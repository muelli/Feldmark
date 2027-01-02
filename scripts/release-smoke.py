#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Starts the release build on an emulator and identifies a card with it.

The instrumented tests use the debug build. Only the release build is shrunk, and R8 can break it alone:
version 117 crashed at every start. This taps through the app from outside, like a user.

Usage: release-smoke.py <signed.apk> <start script of :replay> <recording>   (needs ANDROID_HOME, ANDROID_SERIAL)
"""
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PACKAGE = "io.github.muelli.feldmark"
ADDRESS = "127.0.0.1:18888"


def adb(*args, check=True):
    command = [os.path.join(os.environ["ANDROID_HOME"], "platform-tools", "adb"), *args]
    return subprocess.run(command, check=check, capture_output=True, text=True, timeout=180).stdout


def parse_nodes(xml):
    """(text, centre) of everything on the screen that has a text."""
    nodes = []
    for node in ET.fromstring(xml[xml.index("<?xml"):xml.rindex(">") + 1]).iter("node"):
        text = node.get("text") or node.get("content-desc")
        if text:
            left, top, right, bottom = map(int, re.findall(r"-?\d+", node.get("bounds")))
            nodes.append((text, ((left + right) // 2, (top + bottom) // 2)))
    return nodes


def screen():
    """Empty while the screen moves, because uiautomator waits for a still one."""
    adb("shell", "rm", "-f", "/sdcard/screen.xml")
    adb("shell", "uiautomator", "dump", "/sdcard/screen.xml", check=False)
    xml = adb("shell", "cat", "/sdcard/screen.xml", check=False)
    return parse_nodes(xml) if "<?xml" in xml else []


def crash():
    log = adb("logcat", "-b", "crash", "-d")
    return log if PACKAGE in log else ""


def wait_for(text, seconds=60):
    """The centre of the first node with this text."""
    end = time.monotonic() + seconds
    nodes = []
    while time.monotonic() < end:
        if crash():
            sys.exit(f"The app crashed while waiting for {text!r}:\n{crash()}")
        nodes = screen()
        for found, centre in nodes:
            if found == text:
                print(f"ok: {text}", flush=True)
                return centre
        time.sleep(1)
    sys.exit(f"Not on the screen: {text!r}. There is: {[found for found, _ in nodes]}")


def tap(text, seconds=60):
    x, y = wait_for(text, seconds)
    adb("shell", "input", "tap", str(x), str(y))


def main(apk, replay, recording):
    for scale in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
        adb("shell", "settings", "put", "global", scale, "0")
    adb("uninstall", PACKAGE, check=False)
    adb("logcat", "-b", "crash", "-c")
    adb("install", "-g", apk)  # with all permissions, so that no dialog covers the app
    adb("reverse", "tcp:18888", "tcp:18888")
    proxmark = subprocess.Popen([replay, recording])
    try:
        adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
        wait_for("No Proxmark connected")
        tap("Wi-Fi address of the Proxmark")
        adb("shell", "input", "text", ADDRESS)
        adb("shell", "input", "keyevent", "KEYCODE_ENTER")
        wait_for("Connected", 120)
        tap("Identify")
        wait_for("E0 04 01 50 12 34 56 78", 180)
        # The list of commands is a file in the app.
        tap("Terminal")
        tap("Command")
        adb("shell", "input", "text", "hf%ssear")
        wait_for("search")
        if crash():
            sys.exit(f"The app crashed:\n{crash()}")
    finally:
        proxmark.kill()
    print("The release build works.")


if __name__ == "__main__":
    main(*sys.argv[1:])
