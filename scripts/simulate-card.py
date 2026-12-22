#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Play a Proxmark 5 with a card on it, for the RRG client. Until recordings of real cards exist, this makes
the synthetic recordings for :replay and the golden output for :parser. All card numbers are invented.

  scripts/simulate-card.py mifare-classic-1k --port 18889
  LC_ALL=C proxmark3 -p tcp:127.0.0.1:18889 -c "hf search"

A low frequency tag can be on the antenna too: --low em410x, or a capture in the client's own format.
It ends when the client disconnects.
"""
import argparse
import random
import socket
import struct

PING, CAPABILITIES, GET_DEBUG, SET_DEBUG = 0x0109, 0x0112, 0x0120, 0x0114
LF_READ, LF_CONFIG, DOWNLOAD, DOWNLOADED, T55XX_READ = 0x0205, 0x0228, 0x0207, 0x0208, 0x0214
SET_FPGA = 0x013F
READER_14A, COMMAND_15, READER_ICLASS, DROP_FIELD = 0x0385, 0x0313, 0x0394, 0x0430
MAGIC, STATIC_NONCE = 0x0607, 0x0731
REALTIME, SAMPLES = 1 << 30, (1 << 30) - 1  # lf_sample_payload_t
SUCCESS, TIMEOUT = 0, -4
BUFFER = 20000  # Smaller than the real one, because the client reads all of it, and recordings would get large.

# ISO14A_COMMAND in include/mifare.h
CONNECT, APDU, RAW, NO_RATS = 1, 4, 8, 512
WEAK_NONCE = bytes.fromhex("01200145")

FEATURES = ("via_fpc via_usb flash sc fpc fpcdev fpchost lf hitag em4x50 em4x70 zx hfsniff hfplot a b v15 felica legic "
            "iclass seos barcode lcd hflash hsc rdv4 pfl i2c pm5 std").split()
PRESENT = {"via_usb", "lf", "hfsniff", "hfplot", "a", "b", "v15", "felica", "legic", "iclass", "barcode", "pm5", "std"}


def crc(data, start, final):
    value = start
    for byte in data:
        value ^= byte
        for _ in range(8):
            value = value >> 1 ^ (0x8408 if value & 1 else 0)
    return struct.pack("<H", value ^ final)


def crc_a(data):
    return data + crc(data, 0x6363, 0)


def crc_15(data):
    return data + crc(data, 0xFFFF, 0xFFFF)


class Card14A:
    def __init__(self, uid, atqa, sak, ats="", version="", version_l4="", magic=0, nonce=None, config=""):
        self.uid, self.atqa, self.sak = bytes.fromhex(uid), bytes.fromhex(atqa)[::-1], sak
        self.ats = crc_a(bytes.fromhex(ats)) if ats else b""
        self.version, self.version_l4 = bytes.fromhex(version), bytes.fromhex(version_l4)
        self.magic, self.nonce, self.config = magic, nonce, bytes.fromhex(config)

    def select(self, rats):
        ats = self.ats if rats else b""
        status = 1 if ats else 2
        card = self.uid.ljust(10, b"\0") + bytes([len(self.uid)]) + self.atqa + bytes([self.sak, len(ats)])
        return struct.pack("<HBB", 0, status, 0) + card + ats.ljust(256, b"\0")

    def raw(self, sent):
        if sent[:1] == b"\xE0":
            return self.ats
        if sent == b"\x60" and self.version:
            return crc_a(self.version)
        if sent[:1] == b"\x60" and len(sent) == 2 and self.nonce:
            return self.nonce
        if sent[:1] == b"\xCF" and self.config:  # Gen 4 GTU, with the password 00000000
            return crc_a(self.config) if sent[5:6] == b"\xC6" else b""
        return b""

    def answer(self, command, data):
        if command == MAGIC:
            return [(SUCCESS, struct.pack("<H", self.magic))]
        if command == STATIC_NONCE:
            return [(SUCCESS, b"\x02")] if self.nonce else None
        if command != READER_14A:
            return None
        flags, _, _, size, _ = struct.unpack_from("<IIIHH", data)
        sent, replies = data[16:16 + size], []
        if flags & CONNECT:
            replies.append((SUCCESS, self.select(not flags & NO_RATS and self.sak & 0x20)))
        if flags & RAW or flags & APDU:
            if flags & APDU:
                received = crc_a(self.version_l4) if sent[:2] == b"\x90\x60" and self.version_l4 else b""
            else:
                received = self.raw(sent)
            replies.append((SUCCESS, struct.pack("<HBB", len(received), 0, 0) + received))
        return replies or [(SUCCESS, bytes(4))]


class Card15:
    def __init__(self, uid, info):
        self.uid = bytes.fromhex(uid)[::-1]
        self.info = bytes.fromhex(info)  # from the flags byte on, without the UID

    def answer(self, command, data):
        if command != COMMAND_15:
            return None
        sent = data[3:]
        if sent[1] == 0x01:  # inventory
            return [(SUCCESS, crc_15(b"\0\0" + self.uid))]
        if sent[1] == 0x2B and self.info:  # get system information
            return [(SUCCESS, crc_15(b"\0" + self.info[:1] + self.uid + self.info[1:]))]
        return [(SUCCESS, crc_15(b"\x01\x01"))]  # not supported


class CardIclass:
    def __init__(self, csn, issuer):
        config, purse = "12FFFFFF7F1FFF3C", "FEFFFFFFFFFFFFFF"
        self.header = bytes.fromhex(csn + config + purse) + bytes(16) + bytes.fromhex(issuer)

    def answer(self, command, _):
        return [(SUCCESS, b"\x0F" + self.header)] if command == READER_ICLASS else None


CARDS = {
    "none": None,
    "mifare-classic-1k": Card14A("9A3B5C7D", "0004", 0x08, nonce=WEAK_NONCE),
    "mifare-classic-4k": Card14A("04A1B2C3D4E5F6", "0042", 0x18, nonce=bytes.fromhex("5A17C9E3")),
    "mifare-classic-gen1a": Card14A("11223344", "0004", 0x08, magic=0x0001, nonce=WEAK_NONCE),
    "mifare-classic-gen4": Card14A("11223344", "0004", 0x08, magic=0x0100, nonce=WEAK_NONCE, config=(
        "00000000000002090978009102BDAC19131011121314151604001800FF0002FD")),
    "ntag215": Card14A("04A1B2C3D4E5F6", "0044", 0x00, version="0004040201001103"),
    "desfire-ev2": Card14A("04A1B2C3D4E5F6", "0344", 0x20, ats="067577810280", version_l4="04010112001A0591AF"),
    "seos": Card14A("08A1B2C3", "0001", 0x20, ats="0578778002"),
    "iso15693-em": Card15("E016246612345678", "0F0000330302"),
    "iso15693-slix": Card15("E004015012345678", "0F00001B0301"),
    "iso15693-plain": Card15("E007800012345678", ""),
    "iclass-legacy": CardIclass("1A2B3C01F8FF12E0", "FFFFFFFFFFFFFFFF"),
    "iclass-se": CardIclass("1A2B3C01F8FF12E0", "FFFFFF0006FFFFFF"),
}


def em410x(number):
    """What an EM410x card sends: Manchester code, 64 samples per bit."""
    rows = [[int(digit, 16) >> i & 1 for i in (3, 2, 1, 0)] for digit in f"{number:010x}"]
    bits = [1] * 9 + [bit for row in rows for bit in (*row, sum(row) % 2)] + [sum(column) % 2 for column in zip(*rows)] + [0]
    return bytes(level for bit in bits * 4 for level in ([200] * 32 + [56] * 32 if bit else [56] * 32 + [200] * 32))


def noise():
    generator = random.Random(1)
    return bytes(128 + generator.randint(-2, 2) for _ in range(12000))


def capture(path):
    with open(path, encoding="ascii") as file:
        return bytes(min(max(int(line) + 128, 0), 255) for line in file)


class Proxmark:
    def __init__(self, card, field, page1=None):
        self.card, self.field, self.page1 = card, field, page1
        self.samples = field

    def answer(self, command, data):
        """A list of (command, status, data), or raw samples."""
        if command == PING:
            return [(command, SUCCESS, data)]
        if command == CAPABILITIES:
            bits = sum(1 << i for i, name in enumerate(FEATURES) if name in PRESENT)
            return [(command, SUCCESS, struct.pack("<BIIIHHB", 13, 115200, BUFFER, bits, 4096, 4096, 2))]
        if command == GET_DEBUG:
            return [(command, SUCCESS, b"\x01")]
        if command in (SET_DEBUG, DROP_FIELD, SET_FPGA):
            return [(command, SUCCESS, b"")]
        if command == LF_CONFIG:
            return [(command, SUCCESS, struct.pack("<bbbhhi?", 1, 8, 1, 95, 0, 0, False))]
        if command == T55XX_READ:
            self.samples = self.page1 or noise()
            return [(command, SUCCESS, b"")]
        if command == LF_READ:
            self.samples = self.field
            wanted, = struct.unpack_from("<I", data)
            if wanted & REALTIME:
                return (self.field * (1 + (wanted & SAMPLES) // len(self.field)))[:wanted & SAMPLES]
            return [(command, SUCCESS, struct.pack("<I", 8 * len(self.samples)))]
        if command == DOWNLOAD:
            start, size = struct.unpack_from("<II", data)
            wanted = self.samples[start:start + size].ljust(size, b"\x80")
            parts = [wanted[i:i + 500] for i in range(0, size, 500)]
            return [(DOWNLOADED, SUCCESS, struct.pack("<I", 500 * i) + part) for i, part in enumerate(parts)] + [
                (command, SUCCESS, b"")]
        replies = self.card.answer(command, data) if self.card else None
        return [(command, *reply) for reply in replies] if replies else [(command, TIMEOUT, b"")]

    def serve(self, connection):
        buffer = b""
        while received := connection.recv(65536):
            buffer += received
            while len(buffer) >= 8:
                length, command = struct.unpack_from("<HH", buffer, 4)
                size = (length & 0x7FFF) + 10
                if len(buffer) < size:
                    break
                answer = self.answer(command, buffer[8:size - 2])
                if isinstance(answer, bytes):
                    connection.sendall(answer)
                    answer = []
                for code, status, data in answer:
                    head = struct.pack("<HbbH", len(data) | 0x8000, status, 0, code)
                    connection.sendall(b"PM3b" + head + data + b"b3")
                buffer = buffer[size:]


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("card", help="one of: " + ", ".join(CARDS))
    parser.add_argument("--low", help="em410x, or a .pm3 file")
    parser.add_argument("--page1", help="a .pm3 file that a T5577 answers with when its page 1 is read")
    parser.add_argument("--port", type=int, default=18889)
    parser.add_argument("--ready", action="store_true", help="print a line once the client can connect")
    args = parser.parse_args()
    if args.low == "em410x":
        field = em410x(0x0102030405)
    else:
        field = capture(args.low) if args.low else noise()
    proxmark = Proxmark(CARDS[args.card], field, args.page1 and capture(args.page1))
    with socket.create_server(("127.0.0.1", args.port)) as server:
        if args.ready:
            print("ready", flush=True)
        connection, _ = server.accept()
        with connection:
            try:
                proxmark.serve(connection)
            except ConnectionResetError:
                pass


if __name__ == "__main__":
    main()
