#!/usr/bin/env python3
import io
from pathlib import Path
import socket
import struct
import tempfile
from threading import Thread
import unittest

from replay_session import capture_status, compare
from smoke_server import receive


# record layouts from the pinned src/rig/session.calx; not emitted by the parser under test
STEP = bytes.fromhex("ff0000000b 7374657020737461747573")
RESPONSE = bytes.fromhex("0100000004 00027b7d")  # status response containing "{}"
PONG = bytes.fromhex("0100000009 0100000000000004d2")  # upstream ping nonce, 1234
CAPTURE = STEP + RESPONSE + PONG


def mark(value):
    raw = value.encode("utf-8")
    return struct.pack(">Bi", 255, len(raw)) + raw


class ReplaySessionTest(unittest.TestCase):
    def check(self, a, b):
        return compare(io.BytesIO(a), io.BytesIO(b))

    def test_exact_ordered_match(self):
        result = self.check(CAPTURE, CAPTURE)
        self.assertEqual("match", result["status"])
        self.assertEqual(2, result["matching_packet_records"])
        self.assertIsNone(result["first_difference"])

    def test_first_different_body_byte(self):
        changed = CAPTURE[:-1] + b"\xd3"
        result = self.check(CAPTURE, changed)
        self.assertEqual("mismatch", result["status"])
        diff = result["first_difference"]
        self.assertEqual((3, 8), (diff["record"], diff["body_byte_offset"]))
        self.assertEqual({"step": "status", "state": "status", "id": 1, "size": 9},
                         {k: v for k, v in diff["candidate"].items() if k != "sha256"})
        self.assertNotEqual(diff["reference"]["sha256"], diff["candidate"]["sha256"])

    def test_missing_packet_wrong_state_and_step(self):
        self.assertEqual("mismatch", self.check(CAPTURE, STEP + RESPONSE)["status"])
        wrong_state = CAPTURE[:-len(PONG)] + b"\x02" + PONG[1:]
        result = self.check(CAPTURE, wrong_state)
        self.assertEqual("login", result["first_difference"]["candidate"]["state"])
        self.assertEqual("mismatch", result["status"])
        result = self.check(CAPTURE, mark("step play") + RESPONSE + PONG)
        self.assertEqual(1, result["first_difference"]["record"])

    def test_incomplete_cannot_pass(self):
        for value in ("timeout", "timeout before the last step", "undecodable"):
            with self.subTest(value=value):
                broken = CAPTURE + mark(value)
                result = self.check(broken, broken)
                self.assertEqual("incomplete", result["status"])
                self.assertEqual([value], result["candidate"]["failed_markers"])
        self.assertEqual("incomplete", self.check(STEP, STEP)["status"])

    def test_malformed(self):
        for broken in (b"\xff", b"\xff\xff\xff\xff\xff", b"\xff\x00\x00\x10\x01",
                       b"\xff\x00\x00\x00\x01\xfe", b"\x05" + PONG[1:],
                       STEP + RESPONSE[:-1], RESPONSE, STEP + bytes.fromhex("010000000180")):
            with self.subTest(broken=broken), self.assertRaises(ValueError):
                self.check(CAPTURE, broken)

    def test_capture_status(self):
        for pong in (PONG[5:], PONG[5:-1] + b"\xd3"):
            with self.subTest(pong=pong), tempfile.TemporaryDirectory() as temp, socket.socket() as local:
                local.bind(("127.0.0.1", 0))
                local.listen(1)
                local.settimeout(4)
                port = local.getsockname()[1]
                observed = []

                def server():
                    try:
                        client, _ = local.accept()
                        with client, client.makefile("rb") as requests:
                            client.settimeout(4)
                            observed.extend([receive(requests), receive(requests)])
                            client.sendall(b"\x04" + RESPONSE[5:])
                            observed.append(receive(requests))
                            client.sendall(b"\x09" + pong)
                    except Exception as exc:
                        observed.append(exc)

                thread = Thread(target=server)
                thread.start()
                path = Path(temp) / "status.bin"
                try:
                    if pong == PONG[5:]:
                        capture_status(port, path)
                        self.assertEqual(CAPTURE, path.read_bytes())
                    else:
                        with self.assertRaisesRegex(ValueError, "nonce"):
                            capture_status(port, path)
                        self.assertFalse(path.exists())
                finally:
                    thread.join(5)
                self.assertFalse(thread.is_alive())
                self.assertEqual([bytes.fromhex("008b0609") + b"localhost" + port.to_bytes(2, "big") + b"\1",
                                  b"\0", PONG[5:]], observed)


if __name__ == "__main__":
    unittest.main()
