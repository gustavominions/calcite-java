"""Check paired reporting without launching either adapter."""
import sys
import unittest

sys.dont_write_bytecode = True
from compare_reference_replays import compare


class CompareReferenceReplaysTest(unittest.TestCase):
    def profile(self, tree="a", runtime="j"):
        return {"systems_with_reports": ["linux"], "replay_inputs": {
            "java_tree_sha256": tree, "java_assets_sha256": {}, "native_local_game_data": {},
            "java_runtime_by_system": {"linux": runtime},
            "options_by_system": {"linux": {}},
        }, "axes": {"original_calcite": {"full_match": False}}}

    def test_separate_evidence_and_different_inputs(self):
        old, new = self.profile(), self.profile(tree="b", runtime="k")
        result = compare({"baseline": old, "faf2c24c": new})
        self.assertFalse(result["same_java_inputs"])
        self.assertEqual(result["same_runtime_and_options_by_shared_system"], {"linux": False})
        self.assertIs(result["profiles"]["baseline"], old)
        self.assertIs(result["profiles"]["faf2c24c"], new)
        self.assertFalse(result["server_parity_claim"])

    def test_missing_runtime_is_not_equivalent(self):
        result = compare({"baseline": self.profile(runtime=None), "faf2c24c": self.profile(runtime=None)})
        self.assertTrue(result["same_java_inputs"])
        self.assertEqual(result["same_runtime_and_options_by_shared_system"], {"linux": False})
