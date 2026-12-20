#!/usr/bin/env python3
"""Check coverage classification without launching Java or native adapters."""
import sys
import unittest

sys.dont_write_bytecode = True
from coverage_inventory import case_state, gate_passes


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
        self.assertEqual(case_state({"comparison_unsupported"}), "pending")
        self.assertEqual(case_state({"java_error"}), "failed")

    def test_axes_are_gated_independently(self):
        totals = {"original_calcite": {"match": 2}, "vanilla_goldens": {"match": 1, "unverified": 1}}
        self.assertTrue(gate_passes(totals, "native-full"))
        self.assertFalse(gate_passes(totals, "vanilla-full"))
        self.assertFalse(gate_passes(totals, "both-full"))
        self.assertTrue(gate_passes(totals, "observe"))

    def test_empty_evidence_never_passes(self):
        self.assertFalse(gate_passes({"original_calcite": {}, "vanilla_goldens": {}}, "both-full"))


if __name__ == "__main__":
    unittest.main()
