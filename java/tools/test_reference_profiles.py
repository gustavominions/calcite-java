"""Keep the synced source separate from the existing sealed replay evidence."""
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from parity_inventory import native_receipt_hash, reference_description
from merge_parity_inventory import report_profile
from reference_profiles import MANIFEST, load_manifest, sha, validate_checkout
from score_oracle import main as score_main


BASELINE = "2246d8100a78d9ab7784a3907e5d95fb0e051c80"
SYNCED = "faf2c24c2dcfba01d0c4c6195a942c7e0902e8f1"
CORPUS_SHA = "271c9abae736856d71ab0364fa1034b6fd829015b2303de2fc2f392916387079"


class ReferenceProfilesTest(unittest.TestCase):
    def test_missing_intrinsics_hashes_are_reported_before_java_launch(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            expected = root / "expected" / "26.4.1" / "intrinsics"
            with patch("score_oracle.validate_checkout", return_value=BASELINE), \
                    patch("score_oracle.subprocess.Popen") as launch, \
                    patch("sys.argv", ["score_oracle.py", "--upstream", str(root), "--intrinsics"]), \
                    patch("sys.stderr", new_callable=io.StringIO) as err:
                self.assertEqual(score_main(), 2)
            self.assertEqual(err.getvalue(), f"oracle error: no expected hashes found in {expected}\n")
            launch.assert_not_called()

    def test_same_sealed_corpus_has_distinct_reference_identity(self):
        old, old_id = load_manifest()
        new, new_id = load_manifest("faf2c24c")
        self.assertEqual(old_id, CORPUS_SHA)
        self.assertEqual(old["source_commit"], BASELINE)
        self.assertEqual(new, {**old, "source_commit": SYNCED})
        self.assertEqual(new["recorded_cases"], 85_976)
        self.assertNotEqual(old_id, new_id)
        with self.assertRaisesRegex(ValueError, "unknown reference profile"):
            load_manifest(SYNCED + "-arbitrary")

        old_ref = reference_description(old, {}, {}, old_id)
        new_ref = reference_description(new, {}, {}, new_id)
        with self.assertRaisesRegex(ValueError, "report reference differs"):
            report_profile({"schema_version": 1, "reference": old_ref}, new_ref)

    def test_current_reference_pins_distinct_source_and_compiler(self):
        old, old_id = load_manifest("faf2c24c")
        new, new_id = load_manifest("1644c95e")
        self.assertEqual(new, {**old, "source_commit": "1644c95eee1d00e37f5a1442c961dde3dc5e6620",
                               "calx_commit": "ebb0c2e661e7ae21bfbaeb844eab03fb7779d007"})
        self.assertNotEqual(old_id, new_id)
        self.assertEqual(new["recorded_cases"], 85_976)

    def test_latest_native_revision_preserves_the_sealed_corpus(self):
        previous, previous_id = load_manifest("1478e4db")
        latest, latest_id = load_manifest("c431579e")
        self.assertEqual(latest, {**previous, "source_commit": "c431579e7a4fb4d0783a245deddd982c4297a398"})
        self.assertNotEqual(previous_id, latest_id)
        self.assertEqual(latest["recorded_cases"], 85_976)

    def test_entity_journal_upstream_uses_same_sealed_corpus(self):
        previous, previous_id = load_manifest("c431579e")
        latest, latest_id = load_manifest("6bfff64a")
        self.assertEqual(latest, {**previous, "source_commit": "6bfff64aa4dc04927f29af773d36a139e0f3042b"})
        self.assertNotEqual(previous_id, latest_id)
        self.assertEqual(latest["recorded_cases"], 85_976)

    def test_december_23_upstream_keeps_corpus_but_changes_compiler(self):
        previous, previous_id = load_manifest("6bfff64a")
        latest, latest_id = load_manifest("19e1adf0")
        self.assertEqual(latest, {**previous,
            "source_commit": "19e1adf0a81cc417912f7ee7e5d18f5f9ff448d4",
            "calx_commit": "d41d6e119a66983359184bdde464281da7c4debb"})
        self.assertNotEqual(previous_id, latest_id)
        self.assertEqual(latest["recorded_cases"], 85_976)

    def test_crash_protocol_upstream_retains_sealed_corpus(self):
        previous, previous_id = load_manifest("19e1adf0")
        latest, latest_id = load_manifest("c469ddf9")
        self.assertEqual(latest, {**previous,
            "source_commit": "c469ddf9f1ec0f855f971fd04e095799028a96a3"})
        self.assertNotEqual(previous_id, latest_id)
        self.assertEqual(latest["recorded_cases"], 85_976)

    def test_physics_upstream_retains_sealed_corpus(self):
        previous, previous_id = load_manifest("c469ddf9")
        latest, latest_id = load_manifest("3184491e")
        self.assertEqual(latest, {**previous,
            "source_commit": "3184491e0766ede4617a67c5fac9d27176457cb8"})
        self.assertNotEqual(previous_id, latest_id)
        self.assertEqual(latest["recorded_cases"], 85_976)

    def test_profile_refuses_changed_corpus_and_wrong_checkout(self):
        with tempfile.TemporaryDirectory() as tmp:
            altered = Path(tmp) / "manifest.json"
            altered.write_bytes(MANIFEST.read_bytes() + b" ")
            with patch("reference_profiles.MANIFEST", altered):
                with self.assertRaisesRegex(ValueError, "corpus manifest differs"):
                    load_manifest("faf2c24c")
        old, _ = load_manifest()
        new, _ = load_manifest("faf2c24c")
        with patch("reference_profiles.subprocess.check_output", return_value=SYNCED + "\n"):
            self.assertEqual(validate_checkout(Path("."), new), SYNCED)
            with self.assertRaisesRegex(ValueError, f"expected {BASELINE}, got {SYNCED}"):
                validate_checkout(Path("."), old)

    def test_receipt_cannot_cross_profiles_even_for_identical_binary(self):
        old, _ = load_manifest()
        new, _ = load_manifest("faf2c24c")
        with tempfile.TemporaryDirectory() as tmp:
            binary = Path(tmp) / "rig"
            binary.write_bytes(b"fixture")
            receipt = Path(tmp) / "rig.json"
            for current, other in ((old, new), (new, old)):
                receipt.write_text(json.dumps({
                    "source_commit": current["source_commit"], "calx_commit": current["calx_commit"],
                    "target": "src/rig/adapter.calx", "release": True, "binary_sha256": sha(binary.read_bytes()),
                }), encoding="utf-8")
                self.assertIsNotNone(native_receipt_hash(receipt, binary, current))
                with self.assertRaisesRegex(ValueError, "receipt source revision differs"):
                    native_receipt_hash(receipt, binary, other)


if __name__ == "__main__":
    unittest.main()
