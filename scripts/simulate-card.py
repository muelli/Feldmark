#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Play a Proxmark 5 with a card on it, for the RRG client. Until recordings of real cards exist, this makes
the synthetic recordings for :replay and the golden output for :parser. All card numbers are invented.

  scripts/simulate-card.py mifare-classic-1k --port 18889
  LC_ALL=C proxmark3 -p tcp:127.0.0.1:18889 -c "hf search"

The cards "blank-gen1a" and "blank-gen2" can be written, the ID included. "mifare-classic-keys" has contents, and
keys to find. With --reader, a reader is there too: it
tries to log in to the card that the client imitates. The iCLASS, ISO 15693 and NTAG cards have contents too.
"iso15693-magic" and "ntag215-magic" take another ID. "iso15693-magic-v3" does so until it is finalised, and is
broken for good by a wrong write before that.

A low frequency tag can be on the antenna too: --low em410x, or a capture in the client's own format.
--low t5577 is a chip that can be written, and t5577-password is one that is locked.
It ends when the client disconnects.
"""
import argparse
import pathlib
import random
import socket
import struct

PING, CAPABILITIES, GET_DEBUG, SET_DEBUG = 0x0109, 0x0112, 0x0120, 0x0114
LF_READ, LF_CONFIG, DOWNLOAD, DOWNLOADED, T55XX_READ = 0x0205, 0x0228, 0x0207, 0x0208, 0x0214
SET_FPGA = 0x013F
PRINT, VERSION, STATUS, RESET = 0x0100, 0x0107, 0x0108, 0x0004
AUTO_OFF, WIFI, NAME, WIFI_SLEEP, BLUETOOTH = 0x017B, 0x017C, 0x017F, 0x0182, 0x0183
SNIFF_14A, SNIFF_15, SNIFF_ICLASS, SNIFF_LF = 0x0383, 0x0312, 0x0392, 0x0360
READER_14A, COMMAND_15, READER_ICLASS, DROP_FIELD = 0x0385, 0x0313, 0x0394, 0x0430
MAGIC, STATIC_NONCE = 0x0607, 0x0731
EML_CLEAR, EML_SET, EML_GET, EML_LOAD = 0x0601, 0x0602, 0x0603, 0x0604
SIMULATE, NESTED, READ_BLOCK, CHECK_KEYS, CHECK_FAST = 0x0610, 0x0612, 0x0620, 0x0623, 0x0625
SET_MAGIC_BLOCK, WRITE_BLOCK = 0x0605, 0x0629
ENCRYPTED_NONCE, DOWNLOAD_EML, DOWNLOADED_EML, BREAK_LOOP = 0x0732, 0x0110, 0x0111, 0x0118
T55XX_WRITE, HID_CLONE, EM410X_CLONE, T55XX_WAKEUP = 0x0215, 0x0210, 0x0211, 0x0224
LF_UPLOAD, LF_SIMULATE, HID_SIMULATE = 0x0209, 0x020A, 0x020C
FSK_SIMULATE, ASK_SIMULATE, PSK_SIMULATE, NRZ_SIMULATE = 0x021E, 0x021F, 0x0220, 0x0232
SET_UID_15, SET_UID_15_V2, SET_UID_15_V3, FINALIZE_15 = 0x0316, 0x0333, 0x0334, 0x0335
SIMULATE_15, CLEAR_15, SET_15, GET_15 = 0x0311, 0x0330, 0x0331, 0x0332
DUMP_ICLASS, SIMULATE_ICLASS, SET_ICLASS, CHECK_ICLASS, RESTORE_ICLASS = 0x0391, 0x0393, 0x0398, 0x039A, 0x039B
SIMULATE_14A, READ_CARD_UL, WRITE_BLOCK_UL, CONFIG_14A, SET_CONFIG_14A = 0x0384, 0x0721, 0x0722, 0x03B1, 0x03B2
# These go on until the client says stop, or a reader does.
SIMULATIONS = (LF_SIMULATE, HID_SIMULATE, FSK_SIMULATE, ASK_SIMULATE, PSK_SIMULATE, NRZ_SIMULATE, SIMULATE_15, SIMULATE_ICLASS,
               SIMULATE_14A)
REALTIME, SAMPLES = 1 << 30, (1 << 30) - 1  # lf_sample_payload_t
SUCCESS, TIMEOUT, STOPPED, FAILED, WRONG_ANSWER = 0, -4, -5, -10, -16
BUFFER = 20000  # Smaller than the real one, because the client reads all of it, and recordings would get large.

# ISO14A_COMMAND in include/mifare.h
CONNECT, APDU, RAW, NO_RATS = 1, 4, 8, 512
GEN_1A, GEN_2, GEN_NTAG = 0x0001, 0x0004, 0x0040  # MAGIC_FLAG in include/protocols.h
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


class CardUltralight(Card14A):
    """An NTAG 215 with contents: 135 pages. [protected]: from this page on, it wants a password."""

    def __init__(self, uid, magic=0, protected=None):
        super().__init__(uid, "0044", 0x00, version="0004040201001103", magic=magic)
        self.pages = [bytes([page]) * 4 for page in range(135)]
        self.put_id(self.uid)
        self.pages[2] = bytes([self.pages[2][0], 0x48, 0, 0])
        self.pages[3] = bytes.fromhex("E1103E00")
        self.pages[130:] = [bytes.fromhex(page) for page in ("000000BD", "040000FF", "00050000", "FFFFFFFF", "00000000")]
        self.protected = protected or len(self.pages)
        self.memory = b""

    def put_id(self, uid):
        self.pages[0] = uid[:3] + bytes([0x88 ^ uid[0] ^ uid[1] ^ uid[2]])
        self.pages[1] = uid[3:]
        self.pages[2] = bytes([uid[3] ^ uid[4] ^ uid[5] ^ uid[6]]) + self.pages[2][1:]

    def raw(self, sent):
        if sent[:1] == b"\x30" and sent[1] < self.protected:
            return crc_a(b"".join((self.pages * 2)[sent[1]:sent[1] + 4]))
        if sent[:1] == b"\x3C":
            return crc_a(bytes(range(32)))  # signature
        return super().raw(sent)

    def answer(self, command, data):
        if command == READ_CARD_UL:
            first, count = data[1], data[2]
            self.memory = b"".join(self.pages[first:min(first + count, self.protected)])
            return [(SUCCESS, struct.pack("<HI", len(self.memory), 0))]
        if command == WRITE_BLOCK_UL:
            page, content = data[1], data[20:24]
            if self.magic == GEN_NTAG and 0xF0 <= page <= 0xFB:
                return [(SUCCESS, b"")]  # the version, the signature and the password
            if page >= len(self.pages) or page < 4 and not self.magic:
                return [(FAILED, b"")]
            self.pages[page] = content
            self.uid = self.pages[0][:3] + self.pages[1]
            return [(SUCCESS, b"")]
        if command == EML_SET:
            return [(SUCCESS, b"")]
        return super().answer(command, data)


class Card15:
    """[magic]: the command that gives it another ID."""

    def __init__(self, uid, info, magic=None):
        self.uid = bytes.fromhex(uid)[::-1]
        self.info = bytes.fromhex(info)  # from the flags byte on, without the UID
        self.magic = magic
        self.blocks = [bytes([block]) * 4 for block in range(self.info[3] + 1)] if self.info else []

    def answer(self, command, data):
        if command in (SET_UID_15, SET_UID_15_V2, SET_UID_15_V3, FINALIZE_15):
            if command == self.magic:
                self.uid = data[:8][::-1]
            # The second kind does not tell whether it worked.
            return [(SUCCESS if command in (self.magic, SET_UID_15_V2) else WRONG_ANSWER, b"")]
        if command in (CLEAR_15, SET_15):
            return [(SUCCESS, b"")]
        if command == GET_15:
            return [(SUCCESS, self.uid)]
        if command != COMMAND_15:
            return None
        sent = data[3:]
        if sent[1] == 0x01:  # inventory
            return [(SUCCESS, crc_15(b"\0\0" + self.uid))]
        if sent[1] == 0x2B and self.info:  # get system information
            return [(SUCCESS, crc_15(b"\0" + self.info[:1] + self.uid + self.info[1:]))]
        if sent[1] in (0x20, 0x21) and self.blocks:  # read or write a block
            rest = sent[10:-2]
            if rest[0] >= len(self.blocks):
                return [(SUCCESS, crc_15(b"\x01\x10"))]
            if sent[1] == 0x21:
                self.blocks[rest[0]] = rest[1:]
                return [(SUCCESS, crc_15(b"\0"))]
            return [(SUCCESS, crc_15(b"\0" + (b"\0" if sent[0] & 0x40 else b"") + self.blocks[rest[0]]))]
        return [(SUCCESS, crc_15(b"\x01\x01"))]  # not supported


class CardMagicV3(Card15):
    """A magic card of the third kind, see doc/magic_cards_notes.md of the client. Until it is finalised, its first
    0x18 blocks are not memory: the ID is in 0x10 and 0x11, and a wrong word in 0x14 or 0x15 breaks it for good."""

    OPEN = [bytes.fromhex("A52B442C"), bytes.fromhex("21AE9300")]
    CLOSE = [bytes.fromhex("A52B442C"), bytes.fromhex("69E25D00")]

    def __init__(self, uid):
        super().__init__(uid, "0F00004F0301")
        self.blocks = [bytes(4)] * len(self.blocks)
        self.blocks[0x14:0x16] = self.OPEN
        self.open, self.broken = True, False

    def answer(self, command, data):
        if self.broken:
            return None
        if command in (SET_UID_15_V3, FINALIZE_15):
            if not self.open:
                return [(WRONG_ANSWER, b"")]
            if command == SET_UID_15_V3:
                self.uid = data[:8][::-1]
            else:
                self.blocks, self.open = self.blocks[0x18:] + [bytes(4)] * 0x18, False
            return [(SUCCESS, b"")]
        if self.open and command == COMMAND_15 and data[4] == 0x21:
            block, content = data[13], data[14:18]
            if block in (0x10, 0x11):
                start = 4 * (block - 0x10)
                self.uid = self.uid[:start] + content + self.uid[start + 4:]
            elif block in (0x14, 0x15) and content != self.CLOSE[block - 0x14]:
                self.broken = True
                return None
        return super().answer(command, data)


class CardIclass:
    """[key] opens it. [mac] is what the client works out for that key and this card. The cipher is not here."""

    def __init__(self, csn, issuer, key="", mac=""):
        config, purse = "12FFFFFF7F1FFF3C", "FEFFFFFFFFFFFFFF"
        self.header = bytes.fromhex(csn + config + purse) + bytes(16) + bytes.fromhex(issuer)
        self.blocks = [self.header[i:i + 8] for i in range(0, 48, 8)] + [bytes([block]) * 8 for block in range(6, 32)]
        self.key, self.mac = bytes.fromhex(key), bytes.fromhex(mac)
        self.memory = b""

    def answer(self, command, data):
        if command == READER_ICLASS:
            return [(SUCCESS, b"\x0F" + self.header)]
        if command == CHECK_ICLASS:
            macs = [data[4 + 4 * i:8 + 4 * i] for i in range(struct.unpack_from("<H", data, 2)[0])]
            return [(SUCCESS, struct.pack("<H", macs.index(self.mac)))] if self.mac in macs else [(FAILED, b"")]
        if command == DUMP_ICLASS:
            _, first, last = data[16:19]
            if data[:8] != self.key:
                return [(SUCCESS, bytes(7))]
            self.memory = b"".join(self.blocks)
            return [(SUCCESS, struct.pack("<BHI", 1, last - first + 1, 0))]
        if command == RESTORE_ICLASS:
            if data[:8] != self.key:
                return [(FAILED, b"")]
            for i in range(data[16]):
                self.blocks[data[17 + 9 * i]] = data[18 + 9 * i:26 + 9 * i]
            return [(SUCCESS, b"")]
        return [(SUCCESS, b"")] if command == SET_ICLASS else None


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
    "ntag215": CardUltralight("04A1B2C3D4E5F6"),
    "ntag215-password": CardUltralight("04A1B2C3D4E5F6", protected=0x20),
    "ntag215-magic": CardUltralight("04112233445566", magic=GEN_NTAG),
    "desfire-ev2": Card14A("04A1B2C3D4E5F6", "0344", 0x20, ats="067577810280", version_l4="04010112001A0591AF"),
    "seos": Card14A("08A1B2C3", "0001", 0x20, ats="0578778002"),
    "iso15693-em": Card15("E016246612345678", "0F0000330302"),
    "iso15693-slix": Card15("E004015012345678", "0F00001B0301"),
    "iso15693-plain": Card15("E007800012345678", ""),
    "iso15693-slix2": Card15("E004010812345678", "0F00004F0301"),
    "iso15693-magic": Card15("E004015011223344", "0F00001B0301", SET_UID_15),
    "iso15693-magic-v3": CardMagicV3("E004010811223344"),
    "iclass-legacy": CardIclass("1A2B3C01F8FF12E0", "FFFFFFFFFFFFFFFF", "AEA684A6DAB23278", "572782b2"),
    "iclass-se": CardIclass("1A2B3C01F8FF12E0", "FFFFFF0006FFFFFF"),
}


def em410x_bits(number):
    rows = [[int(digit, 16) >> i & 1 for i in (3, 2, 1, 0)] for digit in f"{number:010x}"]
    return [1] * 9 + [bit for row in rows for bit in (*row, sum(row) % 2)] + [sum(column) % 2 for column in zip(*rows)] + [0]


def em410x(number):
    """What an EM410x card sends: Manchester code, 64 samples per bit."""
    return bytes(level for bit in em410x_bits(number) * 4 for level in ([200] * 32 + [56] * 32 if bit else [56] * 32 + [200] * 32))


class T5577:
    """A chip that sends its blocks, for the two ways to send that the clones here use."""

    def __init__(self, locked=False):
        self.blocks = [0x000880E0] + [0] * 7
        self.page1 = [0, 0xE0150A48, 0x1234ABCD, 0]
        if locked:
            self.blocks = [0x00148050, 0xFF8C6500, 0x5A5A5A5A, 0, 0, 0, 0, 0x51243648]

    @property
    def locked(self):
        return self.blocks[0] & 0x10

    def send(self, blocks):
        bits = [block >> i & 1 for block in blocks for i in range(31, -1, -1)]
        bits *= 1 + 12000 // (50 * len(bits))
        if self.blocks[0] >> 12 & 0x1F == 7:  # FSK2a, 50 samples per bit
            samples, phase = [], 0
            for bit in bits:
                for _ in range(50):
                    samples.append(200 if phase < 0.5 else 56)
                    phase = (phase + 1 / (10 if bit else 8)) % 1
            return bytes(samples[:12000])
        if self.blocks[0] >> 12 & 0x1F != 8:  # Manchester
            return noise()
        half = {5: 32, 2: 16}.get(self.blocks[0] >> 18 & 0x3F, 16)
        return bytes(level for bit in bits for level in ([200] * half + [56] * half if bit else [56] * half + [200] * half))[:12000]

    @property
    def field(self):
        return self.send(self.blocks[1:1 + (self.blocks[0] >> 5 & 7)])

    def read(self, data):
        password, block, page, with_password = struct.unpack_from("<IBB?", data)
        if self.locked and not (with_password and password == self.blocks[7]) or block > 7:
            return self.field
        return self.send([(self.page1 if page else self.blocks)[block & 3 if page else block]])

    def write(self, block, value, page1=False):
        (self.page1 if page1 else self.blocks)[block] = value

    def answer(self, command, data):
        if command == T55XX_WRITE:
            value, password, block, flags = struct.unpack_from("<IIBB", data)
            if not self.locked or flags & 1 and password == self.blocks[7]:
                self.write(block, value, flags & 2)
        elif command == HID_CLONE:
            hi2, hi, lo, long_format = struct.unpack_from("<IIIB", data)
            number = hi2 << 64 | hi << 32 | lo
            words = ([number >> i & 0xFFFF for i in range(64, -1, -16)] if long_format else [lo >> 16, lo & 0xFFFF])
            head = number >> 80 & 0xFFFF if long_format else hi & 0xFFF
            data = [0x1D000000 | manchester(head) & 0xFFFFFF] + [manchester(word) for word in words]
            self.blocks[:len(data) + 1] = [0x00107000 | len(data) << 5] + data
        elif command == EM410X_CLONE:
            *_, high, low = struct.unpack_from("<BBBII", data)
            bits = int("".join(map(str, em410x_bits(high << 32 | low))), 2)
            self.blocks[:3] = [0x00148040, bits >> 32, bits & 0xFFFFFFFF]


def manchester(word):
    return int("".join("10" if word >> i & 1 else "01" for i in range(15, -1, -1)), 2)


def noise():
    generator = random.Random(1)
    return bytes(128 + generator.randint(-2, 2) for _ in range(12000))


def capture(path):
    with open(path, encoding="ascii") as file:
        return bytes(min(max(int(line) + 128, 0), 255) for line in file)


class Module:
    """The battery and wireless module of the PM5 and its settings, for the "pm5 bwm" commands."""

    def __init__(self):
        self.name, self.passkey, self.pairing, self.paired, self.idle, self.wifi = b"Proxmark5", b"123456", 0, 2, 0, 0xFF
        self.network = b""

    def answer(self, command, data):
        if command == STATUS:
            lines = ("Battery", "  Charge.............. 80 %  3.98 V  23.5 C  charging 210 mA", "BWM",
                     "  Firmware............ V5 on ESP32-C2, link 1.5 Mbps, BLE advertising")
            return [(PRINT, SUCCESS, b"\x03\x00" + line.encode()) for line in lines] + [(command, SUCCESS, b"")]
        if command == VERSION:
            text = b" [ ARM ]\n  Bootrom.... Iceman/simulated/000000000\n  OS......... Iceman/simulated/000000000\n\x00"
            return [(command, SUCCESS, struct.pack("<III", 0, 0, len(text)) + text)]
        if command == AUTO_OFF:
            _, enabled, idle, unplug = struct.unpack("<BBIB", data) if len(data) == 7 else (1, 0xFF, 0xFFFFFFFF, 0xFF)
            self.idle = self.idle if idle == 0xFFFFFFFF else idle
            return [(command, SUCCESS, struct.pack("<BII6B", 1, self.idle, 5, 0, 1, 1, 1, 1, 0))]
        if command == WIFI:
            if data[0] in (0, 3):
                self.network, self.wifi = data[3:], 2
                return [(command, SUCCESS, bytes([192, 168, 43, 17]))]
            self.wifi = 0xFF if data[0] == 1 else self.wifi
            return [(command, SUCCESS, bytes([self.wifi, 192, 168, 43, 17, 0]) if data[0] == 2 else b"")]
        if command == WIFI_SLEEP:
            return [(command, SUCCESS, bytes([1, self.wifi]))]
        if command == NAME:
            self.name = data[1:] or self.name
            return [(command, SUCCESS, self.name)]
        if command == BLUETOOTH:
            self.pairing = data[1] if data[0] == 2 else self.pairing
            self.passkey = data[1:7] if data[0] == 3 else self.passkey
            self.paired = 0 if data[0] == 4 else self.paired
            paired = b"".join(bytes([0x5A, 0, 0, 0, 0, i, 1]) for i in range(self.paired)).ljust(56, b"\x00")
            return [(command, SUCCESS, bytes([1, 1, self.pairing]) + self.passkey + bytes([11, 11])
                     + bytes.fromhex("582ABD34F182") + self.name.ljust(16, b"\x00") + bytes([self.paired]) + paired)]
        return [] if command == RESET else None


class Proxmark:
    def __init__(self, card, field, page1=None, reader=None, chip=None, trace=b"", module=None):
        self.trace, self.module = trace, module
        self.card, self.page1, self.reader, self.chip = card, page1, reader, chip
        self.quiet = field
        self.samples = self.field
        self.running = None

    @property
    def field(self):
        return self.chip.field if self.chip else self.quiet

    def answer(self, command, data):
        """A list of (command, status, data), or raw samples."""
        if command == PING:
            return [(command, SUCCESS, data)]
        settings = self.module.answer(command, data) if self.module else None
        if settings is not None:
            return settings
        if command == CAPABILITIES:
            bits = sum(1 << i for i, name in enumerate(FEATURES) if name in PRESENT)
            return [(command, SUCCESS, struct.pack("<BIIIHHB", 13, 115200, BUFFER, bits, 4096, 4096, 2))]
        if command == GET_DEBUG:
            return [(command, SUCCESS, b"\x01")]
        if command in (SET_DEBUG, DROP_FIELD, SET_FPGA, SET_CONFIG_14A):
            return [(command, SUCCESS, b"")]
        if command == SIMULATE:
            # No answer as long as no reader comes.
            login = self.reader.login(int.from_bytes(data[3:7], "big")) if self.reader else b""
            return [(command, SUCCESS, login)] if login else []
        if command in (SNIFF_15, SNIFF_ICLASS):
            # Only the button of the Proxmark ends these. Here it is pressed at once.
            self.samples = self.trace
            return [(command, SUCCESS, b"")]
        if command == SNIFF_14A:
            self.running, self.samples = command, self.trace
            return []
        if command in SIMULATIONS:
            self.running = command
            return []
        if command == BREAK_LOOP:
            stopped, self.running = self.running, None
            if stopped == SNIFF_14A:
                return [(stopped, SUCCESS, b"")]
            if stopped == SIMULATE_ICLASS:
                return [(stopped, SUCCESS, bytes(2))]
            return [(stopped, STOPPED, b"")] if stopped and stopped != SIMULATE_14A else []
        if command == LF_UPLOAD:
            return [(command, SUCCESS, b"")]
        if self.chip and command in (T55XX_WRITE, HID_CLONE, EM410X_CLONE):
            self.chip.answer(command, data)
            return [(command, SUCCESS, b"")]
        if command == T55XX_WAKEUP:
            return [(command, SUCCESS, b"")]
        if command == CONFIG_14A:
            return [(command, SUCCESS, bytes(8))]
        if command == LF_CONFIG:
            return [(command, SUCCESS, struct.pack("<bbbhhi?", 1, 8, 1, 95, 0, 0, False))]
        if command == T55XX_READ:
            self.samples = self.chip.read(data) if self.chip else self.page1 or noise()
            return [(command, SUCCESS, b"")]
        if command == SNIFF_LF:
            self.samples = self.field
            return [(command, SUCCESS, struct.pack("<I", 8 * len(self.samples)))]
        if command == LF_READ:
            self.samples = self.field
            wanted, = struct.unpack_from("<I", data)
            if wanted & REALTIME:
                return (self.field * (1 + (wanted & SAMPLES) // len(self.field)))[:wanted & SAMPLES]
            return [(command, SUCCESS, struct.pack("<I", 8 * len(self.samples)))]
        if command == DOWNLOAD:
            return self.download(command, DOWNLOADED, data, self.samples, len(self.trace))
        if command == DOWNLOAD_EML:
            return self.download(command, DOWNLOADED_EML, data, bytes(self.card.memory))
        replies = self.card.answer(command, data) if self.card else None
        if command in (DUMP_ICLASS, READ_CARD_UL) and replies:
            self.samples = self.card.memory
        return [(command, *reply) for reply in replies] if replies else [(command, TIMEOUT, b"")]

    @staticmethod
    def download(command, part_command, data, memory, trace=0):
        start, size = struct.unpack_from("<II", data)
        wanted = memory[start:start + size].ljust(size, b"\x80")
        parts = [wanted[i:i + 500] for i in range(0, size, 500)]
        return [(part_command, SUCCESS, struct.pack("<I", 500 * i) + part) for i, part in enumerate(parts)] + [
            (command, SUCCESS, struct.pack("<II", size, trace) if trace else b"")]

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
    parser.add_argument("--low", help="em410x, t5577, t5577-password, or a .pm3 file")
    parser.add_argument("--trace", type=pathlib.Path, help="a .trace file: what the Proxmark has sniffed")
    parser.add_argument("--module", action="store_true", help="with a battery and wireless module that has settings")
    parser.add_argument("--page1", help="a .pm3 file that a T5577 answers with when its page 1 is read")
    parser.add_argument("--port", type=int, default=18889)
    parser.add_argument("--ready", action="store_true", help="print a line once the client can connect")
    args = parser.parse_args()
    chip = T5577(args.low == "t5577-password") if args.low in ("t5577", "t5577-password") else None
    if chip:
        field = b""
    elif args.low == "em410x":
        field = em410x(0x0102030405)
    else:
        field = capture(args.low) if args.low else noise()
    proxmark = Proxmark(CARDS[args.card], field, args.page1 and capture(args.page1),
                         Reader(CARDS[args.card]) if args.reader else None, chip,
                         args.trace.read_bytes() if args.trace else b"", Module() if args.module else None)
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
