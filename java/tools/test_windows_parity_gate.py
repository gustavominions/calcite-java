#!/usr/bin/env python3
"""Unit checks for Windows gate accounting without launching adapters."""
import sys
import unittest

sys.dont_write_bytecode = True
from windows_parity_gate import AXES, PROBES, summarize, windows_results


class WindowsGateTest(unittest.TestCase):
    def report(self):
        return {"replay_inputs": {"system": "windows"}, "platform": "Windows-11",
                "native_build_receipt_verified": True, "native_receipt_sha256": "a" * 64,
                "selected_probes": list(PROBES), "selected_native_probes": list(PROBES),
                "native_local_game_data": {"present": True},
                "axes": {axis: {"remaining_cases": {}} for axis in AXES}}

    def test_only_windows_ids_count_and_failures_remain_visible(self):
        report = self.report()
        report["axes"]["original_calcite"]["remaining_cases"] = {
            "allow_list": {"platform_excluded": ["linux"], "mismatch": [{"case_id": "win-b"}]}}
        cases = {"allow_list": {"win-a", "win-b"}, "packs": {"win-c"}}
        summary = summarize(report, cases)
        self.assertEqual(summary["original_calcite"]["allow_list"], {"match": 1, "mismatch": 1})
        self.assertEqual(summary["vanilla_goldens"]["packs"], {"match": 1})

    def test_gaps_name_only_windows_cases_on_each_axis(self):
        report = self.report()
        report["axes"]["vanilla_goldens"]["remaining_cases"] = {
            "packs": {"mismatch": [{"case_id": "win", "detail": "different"}], "platform_excluded": ["linux"]}}
        _, gaps = windows_results(report, {"allow_list": {"a"}, "packs": {"win"}})
        self.assertEqual(gaps["vanilla_goldens"]["packs"], {"win": "mismatch"})
        self.assertEqual(gaps["original_calcite"]["packs"], {})

    def test_rejects_non_windows_or_unverified_native_evidence(self):
        for field, value in (("platform", "Linux"), ("native_build_receipt_verified", False),
                             ("native_local_game_data", {"present": False})):
            report = self.report()
            report[field] = value
            with self.subTest(field=field), self.assertRaises(ValueError):
                summarize(report, {"allow_list": {"win"}, "packs": {"pack"}})

    def test_duplicate_case_ids_are_rejected(self):
        report = self.report()
        report["axes"]["original_calcite"]["remaining_cases"] = {
            "packs": {"mismatch": ["win"], "java_error": ["win"]}}
        with self.assertRaisesRegex(ValueError, "duplicate case"):
            summarize(report, {"allow_list": {"a"}, "packs": {"win"}})


if __name__ == "__main__":
    unittest.main()
