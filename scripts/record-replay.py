#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Record what an RRG client and a Proxmark say to each other, for the replay in :replay.

The script sits between the two: the client connects to it over TCP on this computer only.

  scripts/record-replay.py --device /dev/ttyACM0 --out hf-search.txt --note "card: none"
  LC_ALL=C proxmark3 -p tcp:127.0.0.1:18888 -c "hf search"

It ends when the client disconnects. The unique IDs of the Proxmark's chips are written as zeros. Everything
else is in the recording as it was sent: card numbers, keys and card contents. Read it before you publish it.
"""
import argparse
import datetime
import os
import re
import select
import socket
import struct
import sys
import termios
import tty

COMMAND = b"PM3a"
RESPONSE = b"PM3b"
# Magic, length and flag, and for responses status and reason; then the command. See pm3_cmd.h.
PREAMBLE = {COMMAND: 8, RESPONSE: 10}
POSTAMBLE = 2
CHECKSUM = b"b3"  # the client accepts this in place of a checksum
ID_REPLIES = {0x010C, 0x0125}  # CMD_MAIN_CHIP_UNIQUEID, CMD_FLASHMEM_GET_ID
ID_TEXT = re.compile(rb"(?i)(unique ?id[^\n\0]{0,60}?0x)([0-9a-f]+)")  # in the text of `hw status`
OLD_FRAME = 544  # the format before "NG", without a magic
# The header of the recording, not of this file. REUSE-IgnoreStart
HEADER = """\
# SPDX-FileCopyrightText: {year} Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
"""
# REUSE-IgnoreEnd


class Splitter:
    """Cuts the byte stream of one direction into frames."""

    def __init__(self, magic):
        self.magic = magic
        self.buffer = b""

    def add(self, data):
        self.buffer += data
        frames = []
        while len(self.buffer) >= 6:
            if self.buffer[:4] == self.magic:
                (length,) = struct.unpack_from("<H", self.buffer, 4)
                size = PREAMBLE[self.magic] + (length & 0x7FFF) + POSTAMBLE
            else:
                size = OLD_FRAME
            if len(self.buffer) < size:
                break
            frames.append(self.buffer[:size])
            self.buffer = self.buffer[size:]
        return frames


def mask(reply):
    """Replaces the unique IDs of the Proxmark's chips by zeros of the same length."""
    head = PREAMBLE[RESPONSE]
    if reply[:4] != RESPONSE:
        return reply
    data = reply[head:-POSTAMBLE]
    if struct.unpack_from("<H", reply, 8)[0] in ID_REPLIES:
        masked = bytes(len(data))
    else:
        masked = ID_TEXT.sub(lambda match: match[1] + b"0" * len(match[2]), data)
    return reply if masked == data else reply[:head] + masked + CHECKSUM


def line(direction, frame):
    return f"{direction} {frame.hex()}\n"


def open_device(name):
    """A serial port, or host:port. Returns a file descriptor."""
    if not name.startswith("/"):
        host, port = name.rsplit(":", 1)
        return socket.create_connection((host, int(port))).detach()
    fd = os.open(name, os.O_RDWR | os.O_NOCTTY)
    tty.setraw(fd)
    termios.tcflush(fd, termios.TCIOFLUSH)
    return fd


def write_all(fd, data):
    while data:
        data = data[os.write(fd, data):]


def record(client, device, out):
    """Copies in both directions until one side ends."""
    sides = {
        client: (device, ">", Splitter(COMMAND)),
        device: (client, "<", Splitter(RESPONSE)),
    }
    while True:
        for fd in select.select(list(sides), [], [])[0]:
            target, direction, splitter = sides[fd]
            try:
                data = os.read(fd, 65536)
                write_all(target, data)
            except OSError:
                data = b""
            if not data:
                return
            for frame in splitter.add(data):
                out.write(line(direction, mask(frame) if direction == "<" else frame))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--device", required=True, help="serial port, or host:port")
    parser.add_argument("--out", required=True, help="the file to write; it must not exist")
    parser.add_argument("--port", type=int, default=18888, help="TCP port for the client (default: 18888)")
    parser.add_argument("--note", action="append", default=[], help="a comment, such as the client's commit or the card")
    args = parser.parse_args()

    with open(args.out, "x", encoding="ascii") as out, \
            socket.create_server(("127.0.0.1", args.port)) as server:
        out.write(HEADER.format(year=datetime.date.today().year))
        for note in args.note:
            out.write(f"# {note}\n")
        print(f"waiting for the client on tcp:127.0.0.1:{args.port}", file=sys.stderr)
        connection, _ = server.accept()
        device = open_device(args.device)
        with connection:
            try:
                record(connection.fileno(), device, out)
            finally:
                os.close(device)


if __name__ == "__main__":
    main()
