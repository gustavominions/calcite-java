"""Accounting checks for the E2E fixture runner. No Java process is launched."""
import hashlib
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.dont_write_bytecode = True
from replay_e2e_suite import SUITE, classify, run_case, tree_hash


class ReplayE2ESuiteTest(unittest.TestCase):
    def test_exit_codes_preserve_skips(self):
        self.assertEqual([classify(code) for code in (0, 77, 1, -9)],
                         ["passed", "skipped", "failed", "failed"])

    def test_missing_registry_never_passes_or_launches(self):
        with patch("replay_e2e_suite.subprocess.run") as launch:
            result = run_case("cold_restart", "java", "classes", {}, 10)
        self.assertEqual(result["status"], "skipped")
        launch.assert_not_called()

    def test_timeout_and_launch_error_are_distinct(self):
        for error, status in ((subprocess.TimeoutExpired("java", 1), "timeout"),
                              (FileNotFoundError("java"), "error")):
            with self.subTest(status=status), patch("replay_e2e_suite.subprocess.run", side_effect=error):
                result = run_case("login_configuration", "java", "classes", {}, 1)
                self.assertEqual(result["status"], status)

    def test_classpath_hash_covers_names_contents_and_order(self):
        with tempfile.TemporaryDirectory() as temp:
            a, b = Path(temp) / "a", Path(temp) / "b"
            a.mkdir()
            b.mkdir()
            (a / "A.class").write_bytes(b"one")
            (b / "B.class").write_bytes(b"two")
            original = tree_hash([a, b])
            self.assertNotEqual(original, tree_hash([b, a]))
            (a / "A.class").write_bytes(b"changed")
            self.assertNotEqual(original, tree_hash([a, b]))
            (a / "A.class").write_bytes(b"one")
            (a / "A.class").rename(a / "Other.class")
            self.assertNotEqual(original, tree_hash([a, b]))
            self.assertEqual(len(original), len(hashlib.sha256().hexdigest()))

    def test_each_fixture_class_is_unique(self):
        self.assertEqual(len(SUITE), len({entry[0] for entry in SUITE.values()}))
