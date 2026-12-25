#!/usr/bin/env python3
"""Batch comparison preserves strict individual capture results and exit statuses."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from replay_session import compare_batch
from test_replay_session import CAPTURE, mark

HERE = Path(__file__).resolve().parent


class ReplaySessionBatchTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.manifest = self.root / "pairs.json"
        self.captures = self.root / "captures"
        self.captures.mkdir()
        for name, body in [
            ("good", CAPTURE),
            ("short", CAPTURE[:-1]),
            ("invalid_utf8", CAPTURE + bytes.fromhex("ff00000001fe")),
            ("mismatch", CAPTURE[:-1] + b"\xd3"),
            ("timeout", CAPTURE + mark("timeout")),
        ]:
            (self.captures / name).write_bytes(body)

    @staticmethod
    def pair(name, a="good", b="good"):
        return {"session": name, "reference": f"captures/{a}", "candidate": f"captures/{b}"}

    def write_manifest(self, rows):
        self.manifest.write_text(json.dumps(rows), encoding="utf-8")

    def cli(self, *args):
        # Use a cwd distinct from the manifest directory to prove path resolution
        # is local to the manifest, not to the runner's current directory.
        return subprocess.run([sys.executable, str(HERE / "replay_session.py"), *map(str, args)],
                              cwd=HERE, capture_output=True, text=True, check=False, timeout=10)

    def test_mixed_sessions_continue_and_never_mask_failure(self):
        self.write_manifest([
            self.pair("truncated", b="short"),
            self.pair("valid after bad"),
            self.pair("invalid reference", a="invalid_utf8"),
            self.pair("different", b="mismatch"),
            self.pair("incomplete", a="timeout", b="timeout"),
            self.pair("missing", b="not-present"),
            self.pair("still valid"),
        ])
        result = compare_batch(self.manifest)
        self.assertEqual({"match": 2, "error": 3, "mismatch": 1, "incomplete": 1}, result["counts"])
        self.assertFalse(result["all_selected_matched"])
        rows = result["sessions"]
        self.assertEqual(["error", "match", "error", "mismatch", "incomplete", "error", "match"],
                         [row["status"] for row in rows])
        self.assertIn("truncated record body", rows[0]["reason"])
        self.assertIn("record 4:", rows[2]["reason"])
        self.assertEqual(2, rows[1]["matching_packet_records"])
        self.assertEqual(8, rows[3]["first_difference"]["body_byte_offset"])
        self.assertEqual(["timeout"], rows[4]["candidate"]["failed_markers"])
        self.assertNotIn("matching_packet_records", rows[0])
        proc = self.cli("compare-batch", self.manifest)
        self.assertEqual(1, proc.returncode, proc.stderr)
        self.assertEqual(result, json.loads(proc.stdout))

    def test_all_exact_returns_success(self):
        self.write_manifest([self.pair("first"), self.pair("next")])
        proc = self.cli("compare-batch", self.manifest)
        self.assertEqual(0, proc.returncode, proc.stderr)
        self.assertTrue(json.loads(proc.stdout)["all_selected_matched"])

    def test_malformed_manifest_is_invocation_error(self):
        for rows in ([], {}, [self.pair("x"), self.pair("x")], [{"session": "x", "reference": "a", "candidate": ""}],
                     [{"session": "x", "reference": "a"}], [self.pair("x", b="bad\0path")]):
            with self.subTest(rows=rows):
                self.write_manifest(rows)
                proc = self.cli("compare-batch", self.manifest)
                self.assertEqual(2, proc.returncode)
                self.assertEqual("", proc.stdout)

    def test_single_pair_contract_unchanged(self):
        a = self.captures / "good"
        match = self.cli("compare", a, a)
        self.assertEqual(0, match.returncode)
        self.assertEqual("match", json.loads(match.stdout)["status"])
        bad = self.cli("compare", a, self.captures / "short")
        self.assertEqual(2, bad.returncode)
        self.assertIn("truncated record body", bad.stderr)


if __name__ == "__main__":
    unittest.main()
