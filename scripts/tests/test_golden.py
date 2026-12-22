# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
"""The generator of the golden files: the output as the app sees it, and the simulated Proxmark's frames."""
import copy
import importlib.util
import pathlib
import socket
import struct
import threading
import unittest

SCRIPTS = pathlib.Path(__file__).resolve().parents[1]


def load(name):
    spec = importlib.util.spec_from_file_location(name.replace("-", "_"), SCRIPTS / f"{name}.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


golden, simulator = load("make-golden"), load("simulate-card")


class LinesTest(unittest.TestCase):
    def test_progress_becomes_lines_and_colours_go(self):
        output = "banner\n[usb] pm5 --> hf search\n\r[|] Searching\r[/] \r\n\n[+] \x1b[32mfound\x1b[0m  \n"
        self.assertEqual(list(golden.lines(output, "hf search")), ["[|] Searching", "[/]", "", "", "[+] found", ""])


class SimulatorTest(unittest.TestCase):
    def test_the_mifare_classic_cipher(self):
        # The example of the Proxmark project's mfkey64: a login with the key FFFFFFFFFFFF.
        uid, nonce, reader, reader_answer, card_answer = 0x9C599B32, 0x82A4166C, 0xA1E458CE, 0x6EEA41E0, 0x5CADF439
        cipher = simulator.Crypto1(0xFFFFFFFFFFFF)
        cipher.word(uid ^ nonce)
        for i in range(32):
            # The cipher takes in the reader's plain number, but only the encrypted one is known.
            stream = copy.copy(cipher).bit(0)
            cipher.bit(simulator.bit(reader, i ^ 24) ^ stream)
        self.assertEqual(simulator.successor(nonce, 64) ^ cipher.word(0), reader_answer)
        self.assertEqual(simulator.successor(nonce, 96) ^ cipher.word(0), card_answer)

    def test_a_t5577_sends_what_was_cloned_and_locks(self):
        chip = simulator.T5577()
        clone = struct.pack("<BBBII", 0, 0, 64, 0x01, 0x02030405)
        chip.answer(simulator.EM410X_CLONE, clone)
        self.assertEqual(chip.field, simulator.em410x(0x0102030405)[:12000])
        locked = simulator.T5577(locked=True)
        before = list(locked.blocks)
        locked.answer(simulator.T55XX_WRITE, struct.pack("<IIBB", 1, 0, 1, 0))
        self.assertEqual(locked.blocks, before)
        locked.answer(simulator.T55XX_WRITE, struct.pack("<IIBB", 1, 0x51243648, 1, 1))
        self.assertEqual(locked.blocks[1], 1)

    def test_a_known_checksum(self):
        # The HLTA command of ISO 14443-3
        self.assertEqual(simulator.crc_a(bytes.fromhex("5000")).hex(), "500057cd")

    def test_a_ping_in_pieces(self):
        ours, theirs = socket.socketpair()
        with ours, theirs:
            server = threading.Thread(target=simulator.Proxmark(None, b"").serve, args=(theirs,))
            server.start()
            ping = b"PM3a" + bytes.fromhex("01800901" "2a") + b"a3"
            ours.sendall(ping[:6])
            ours.sendall(ping[6:])
            self.assertEqual(ours.recv(100), b"PM3b" + bytes.fromhex("0180" "0000" "0901" "2a") + b"b3")
            ours.shutdown(socket.SHUT_WR)
            server.join()


if __name__ == "__main__":
    unittest.main()
