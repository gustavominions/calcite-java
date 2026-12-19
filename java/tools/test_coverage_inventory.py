#!/usr/bin/env python3
"""Check coverage classification without launching Java or native adapters."""
import sys
import unittest

sys.dont_write_bytecode = True
from coverage_inventory import case_state


class CoverageStateTest(unittest.TestCase):
    def test_no_evidence_is_unverified(self):
        self.assertEqual(case_state(set()), "unverified")

    def test_match_requires_consistent_evidence(self):
        self.assertEqual(case_state({"match"}), "match")
        self.assertEqual(case_state({"match", "java_unimplemented"}), "failed")
        self.assertEqual(case_state({"match", "mismatch"}), "failed")

    def test_missing_implementations_remain_visible(self):
        self.assertEqual(case_state({"java_unimplemented"}), "pending")
        self.assertEqual(case_state({"native_unimplemented"}), "pending")
        self.assertEqual(case_state({"java_error"}), "failed")


if __name__ == "__main__":
    unittest.main()
