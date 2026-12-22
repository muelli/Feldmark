# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
"""The recorder: frames, both directions, and the end of a session."""
import importlib.util
import io
import pathlib
import socket
import threading
import unittest

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "record-replay.py"
SPEC = importlib.util.spec_from_file_location("record_replay", SCRIPT)
recorder = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(recorder)

PING = bytes.fromhex("504d33610280090101026133")
PONG = bytes.fromhex("504d3362028000000901010262" "33")


class SplitterTest(unittest.TestCase):
    def test_a_frame_in_pieces(self):
        splitter = recorder.Splitter(recorder.COMMAND)
        self.assertEqual(splitter.add(PING[:5]), [])
        self.assertEqual(splitter.add(PING[5:] + PING[:3]), [PING])
        self.assertEqual(splitter.add(PING[3:]), [PING])

    def test_replies_have_a_longer_head(self):
        self.assertEqual(recorder.Splitter(recorder.RESPONSE).add(PONG + PONG), [PONG, PONG])

    def test_the_old_format(self):
        old = bytes(recorder.OLD_FRAME)
        self.assertEqual(recorder.Splitter(recorder.COMMAND).add(old + PING), [old, PING])


class MaskTest(unittest.TestCase):
    @staticmethod
    def reply(command, data, checksum=b"b3"):
        head = b"PM3b" + (len(data) | 0x8000).to_bytes(2, "little") + bytes(2)
        return head + command.to_bytes(2, "little") + data + checksum

    def test_the_id_in_the_status_text(self):
        text = b"\1\0  Unique ID (be).......... 0x%b"
        self.assertEqual(
            recorder.mask(self.reply(0x100, text % b"0123456789ABCDEF", b"\1\2")),
            self.reply(0x100, text % (b"0" * 16)),
        )

    def test_the_replies_that_are_an_id(self):
        for command in recorder.ID_REPLIES:
            self.assertEqual(recorder.mask(self.reply(command, b"\1\2\3")), self.reply(command, bytes(3)))

    def test_other_replies_stay(self):
        other = self.reply(0x385, b"\1\2 0x1234", b"\1\2")
        self.assertEqual(recorder.mask(other), other)


class RecordTest(unittest.TestCase):
    def test_both_directions_pass_unchanged_and_are_written(self):
        client, client_side = socket.socketpair()
        device, device_side = socket.socketpair()
        out = io.StringIO()
        with client, client_side, device, device_side:
            thread = threading.Thread(target=recorder.record, args=(client_side.fileno(), device_side.fileno(), out))
            thread.start()
            client.sendall(PING)
            self.assertEqual(device.recv(100), PING)
            device.sendall(PONG)
            self.assertEqual(client.recv(100), PONG)
            client.shutdown(socket.SHUT_WR)
            thread.join(10)
            self.assertFalse(thread.is_alive())
        self.assertEqual(out.getvalue(), f"> {PING.hex()}\n< {PONG.hex()}\n")


if __name__ == "__main__":
    unittest.main()
