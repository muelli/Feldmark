# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
"""The generator of the golden files: the output as the app sees it, and the simulated Proxmark's frames."""
import importlib.util
import pathlib
import socket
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
