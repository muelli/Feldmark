#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Play a Proxmark 5 with a card on it, for the RRG client. Until recordings of real cards exist, this makes
the synthetic recordings for :replay and the golden output for :parser. All card numbers are invented.

  scripts/simulate-card.py mifare-classic-1k --port 18889
  LC_ALL=C proxmark3 -p tcp:127.0.0.1:18889 -c "hf search"

The cards "blank-gen1a" and "blank-gen2" can be written, the ID included. "mifare-classic-keys" has contents, and
keys to find. With --reader, a reader is there too: it
tries to log in to the card that the client imitates.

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
EML_CLEAR, EML_SET, EML_GET, EML_LOAD = 0x0601, 0x0602, 0x0603, 0x0604
SIMULATE, NESTED, READ_BLOCK, CHECK_KEYS, CHECK_FAST = 0x0610, 0x0612, 0x0620, 0x0623, 0x0625
SET_MAGIC_BLOCK, WRITE_BLOCK = 0x0605, 0x0629
ENCRYPTED_NONCE, DOWNLOAD_EML, DOWNLOADED_EML, BREAK_LOOP = 0x0732, 0x0110, 0x0111, 0x0118
REALTIME, SAMPLES = 1 << 30, (1 << 30) - 1  # lf_sample_payload_t
SUCCESS, TIMEOUT, FAILED = 0, -4, -10
BUFFER = 20000  # Smaller than the real one, because the client reads all of it, and recordings would get large.

# ISO14A_COMMAND in include/mifare.h
CONNECT, APDU, RAW, NO_RATS = 1, 4, 8, 512
GEN_1A, GEN_2 = 0x0001, 0x0004  # MAGIC_FLAG in include/protocols.h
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


def bit(value, position):
    return value >> position & 1


class Crypto1:
    """The cipher of MIFARE Classic, as in common/crapto1 of the client."""

    def __init__(self, key):
        self.odd = self.even = 0
        for i in range(47, 0, -2):
            self.odd = self.odd << 1 | bit(key, i - 1 ^ 7)
            self.even = self.even << 1 | bit(key, i ^ 7)

    def bit(self, data):
        x = self.odd
        index = (0xF22C0 >> (x & 15) & 16 | 0x6C9C0 >> (x >> 4 & 15) & 8 | 0x3C8B0 >> (x >> 8 & 15) & 4
                 | 0x1E458 >> (x >> 12 & 15) & 2 | 0x0D938 >> (x >> 16 & 15) & 1)
        feedback = data ^ (0x29CE5C & self.odd).bit_count() ^ (0x870804 & self.even).bit_count()
        self.odd, self.even = (self.even << 1 | feedback & 1) & 0xFFFFFF, self.odd
        return bit(0xEC57E80A, index)

    def word(self, data):
        """Takes 32 plain bits into the state. Returns the key stream."""
        return sum(self.bit(bit(data, i ^ 24)) << (i ^ 24) for i in range(32))


def successor(nonce, steps):
    """The nonce that a weak card would send this many steps later."""
    x = int.from_bytes(nonce.to_bytes(4, "big"), "little")
    for _ in range(steps):
        x = x >> 1 | ((x >> 16 ^ x >> 18 ^ x >> 19 ^ x >> 21) & 1) << 31
    return int.from_bytes(x.to_bytes(4, "little"), "big")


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


class CardClassic(Card14A):
    """A MIFARE Classic 1K with contents. [keys]: the keys A and B of the sectors that do not have the default key."""

    def __init__(self, uid, keys, magic=0):
        super().__init__(uid, "0004", 0x08, magic=magic, nonce=WEAK_NONCE)
        self.keys = [[bytes.fromhex(key) for key in keys.get(sector, ("FFFFFFFFFFFF",) * 2)] for sector in range(16)]
        self.blocks = [bytes([block]) * 16 for block in range(64)]
        self.blocks[0] = self.uid + bytes([self.uid[0] ^ self.uid[1] ^ self.uid[2] ^ self.uid[3], 0x08, 0x04, 0]) + b"Feldmark"
        for sector, (key_a, key_b) in enumerate(self.keys):
            # Access bits that let nobody read key B, except in sectors with the default key.
            access = "FF078069" if key_b == b"\xFF" * 6 else "7F078869"
            self.blocks[sector * 4 + 3] = key_a + bytes.fromhex(access) + key_b
        self.memory = bytearray(4096)

    @property
    def cuid(self):
        return int.from_bytes(self.uid, "big")

    def write(self, block, data):
        self.blocks[block] = data
        if block == 0:
            self.uid = data[:4]
        if block % 4 == 3:
            self.keys[block // 4] = [data[:6], data[10:]]

    def is_key(self, block, kind, key):
        return block < 64 and self.keys[block // 4][kind & 1] == key

    def read(self, block):
        data = self.blocks[block]
        if block % 4 < 3:
            return data
        return bytes(6) + data[6:10] + (data[10:] if data[6] == 0xFF else bytes(6))

    def key_stream(self, sector, kind, nonce):
        return Crypto1(int.from_bytes(self.keys[sector][kind], "big")).word(self.cuid ^ nonce)

    def nested(self, data):
        block, kind, target, target_kind, _ = data[:5]
        if not self.is_key(block, kind, data[5:11]):
            return struct.pack("<h", TIMEOUT) + bytes(22)
        nonces = [successor(0x01200145, steps) for steps in (160 + target, 960 + target)]
        pairs = b"".join(struct.pack("<II", nonce, self.key_stream(target // 4, target_kind, nonce)) for nonce in nonces)
        return struct.pack("<hBBI", SUCCESS, target, target_kind, self.cuid) + pairs

    def check_fast(self, data):
        keys = [data[13 + 6 * i:19 + 6 * i] for i in range(data[5])]
        if data[1]:
            self.found = {}
        for sector in range(min(data[0], 16)):
            for kind in (0, 1):
                if self.keys[sector][kind] in keys:
                    self.found[sector, kind] = self.keys[sector][kind]
        table = b"".join(self.found.get((i // 2, i % 2), bytes(6)) for i in range(80))
        bits = sum(1 << 2 * sector + kind for sector, kind in self.found)
        # The client reads the first 64 of the 80 bits as a big number, and the last 16 as a little one.
        return len(self.found), table + (bits & (1 << 64) - 1).to_bytes(8, "big") + (bits >> 64).to_bytes(2, "little")

    def load(self):
        """Reads the card into the emulator memory, with the keys that are there."""
        loaded = bytearray(32)
        for block in range(64):
            trailer = (block | 3) * 16
            keys = self.memory[trailer:trailer + 6], self.memory[trailer + 10:trailer + 16]
            if any(self.is_key(block, kind, bytes(key)) for kind, key in enumerate(keys)):
                loaded[block // 8] |= 1 << block % 8
                if block % 4 < 3:
                    self.memory[block * 16:block * 16 + 16] = self.blocks[block]
                else:
                    self.memory[trailer + 6:trailer + 10] = self.blocks[block][6:10]
        return bytes(loaded) + bytes(32)

    def answer(self, command, data):
        if command == CHECK_KEYS:
            kind, block, _, _, count = data[:5]
            found = [key for key in (data[5 + 6 * i:11 + 6 * i] for i in range(count)) if self.is_key(block, kind, key)]
            return [(SUCCESS, found[0] + b"\1" if found else bytes(7))]
        if command == CHECK_FAST:
            return [self.check_fast(data)]
        if command == ENCRYPTED_NONCE:
            return [(SUCCESS, b"\x02" + bytes(13))]  # NONCE_NORMAL
        if command == NESTED:
            return [(SUCCESS, self.nested(data))]
        if command == READ_BLOCK:
            block, kind = data[:2]
            return [(SUCCESS, self.read(block))] if self.is_key(block, kind, data[2:8]) else [(FAILED, b"")]
        if command == EML_LOAD:
            return [(SUCCESS, self.load())]
        if command == SET_MAGIC_BLOCK and self.magic == GEN_1A:
            self.write(data[1], data[2:18])
            return [(SUCCESS, data[2:18])]
        if command == WRITE_BLOCK:
            _, kind, *_, block = data[:10]
            if not self.is_key(block, kind, data[2:8]) or block == 0 and self.magic != GEN_2:
                return [(FAILED, b"")]
            self.write(block, data[10:26])
            return [(SUCCESS, b"")]
        return self.emulator(command, data) or super().answer(command, data)

    def emulator(self, command, data):
        if command == EML_CLEAR:
            self.memory = bytearray(4096)
            return [(SUCCESS, b"")]
        if command == EML_SET:
            block, _, width = struct.unpack_from("<HBB", data)
            self.memory[block * width:block * width + len(data) - 5] = data[5:]
            return [(SUCCESS, b"")]
        if command == EML_GET:
            block, count, width = struct.unpack_from("<HBB", data)
            return [(SUCCESS, bytes(self.memory[block * width:(block + count) * width]))]
        return None


class Reader:
    """A reader that logs in to sector 1 with key A, and then to sector 2 with key B."""

    def __init__(self, card):
        self.logins = iter([(card, 1, 0), (card, 2, 1)])

    def login(self, uid):
        """What the Proxmark collects from two attempts with the same key: a nonces_t. Empty if the reader has gone."""
        card, sector, kind = next(self.logins, (None, 0, 0))
        if card is None:
            return b""
        attempts = []
        for nonce, reader_nonce in ((0x01200145, 0x11223344), (successor(0x01200145, 5000), 0x55667788)):
            cipher = Crypto1(int.from_bytes(card.keys[sector][kind], "big"))
            cipher.word(uid ^ nonce)
            attempts += nonce, cipher.word(reader_nonce) ^ reader_nonce, cipher.word(0) ^ successor(nonce, 64)
        nonce, reader, answer, nonce2, reader2, answer2 = attempts
        return struct.pack("<8I3B", uid, nonce, answer, reader, 0, nonce2, answer2, reader2, sector, kind, 2)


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
    "mifare-classic-keys": CardClassic("9A3B5C7D", {
        0: ("A0A1A2A3A4A5", "B0B1B2B3B4B5"), 1: ("5EC2E7000001", "5EC2E700000B"), 2: ("FFFFFFFFFFFF", "5EC2E7000002")}),
    "blank-gen1a": CardClassic("11223344", {}, GEN_1A),
    "blank-gen2": CardClassic("11223344", {}, GEN_2),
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
    def __init__(self, card, field, page1=None, reader=None):
        self.card, self.field, self.page1, self.reader = card, field, page1, reader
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
        if command == SIMULATE:
            # No answer as long as no reader comes.
            login = self.reader.login(int.from_bytes(data[3:7], "big")) if self.reader else b""
            return [(command, SUCCESS, login)] if login else []
        if command == BREAK_LOOP:
            return []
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
            return self.download(command, DOWNLOADED, data, self.samples)
        if command == DOWNLOAD_EML:
            return self.download(command, DOWNLOADED_EML, data, bytes(self.card.memory))
        replies = self.card.answer(command, data) if self.card else None
        return [(command, *reply) for reply in replies] if replies else [(command, TIMEOUT, b"")]

    @staticmethod
    def download(command, part_command, data, memory):
        start, size = struct.unpack_from("<II", data)
        wanted = memory[start:start + size].ljust(size, b"\x80")
        parts = [wanted[i:i + 500] for i in range(0, size, 500)]
        return [(part_command, SUCCESS, struct.pack("<I", 500 * i) + part) for i, part in enumerate(parts)] + [
            (command, SUCCESS, b"")]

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
    parser.add_argument("--reader", action="store_true", help="with mifare-classic-keys: a reader that knows two of its keys")
    parser.add_argument("--low", help="em410x, or a .pm3 file")
    parser.add_argument("--page1", help="a .pm3 file that a T5577 answers with when its page 1 is read")
    parser.add_argument("--port", type=int, default=18889)
    parser.add_argument("--ready", action="store_true", help="print a line once the client can connect")
    args = parser.parse_args()
    if args.low == "em410x":
        field = em410x(0x0102030405)
    else:
        field = capture(args.low) if args.low else noise()
    proxmark = Proxmark(CARDS[args.card], field, args.page1 and capture(args.page1),
                         Reader(CARDS[args.card]) if args.reader else None)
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
