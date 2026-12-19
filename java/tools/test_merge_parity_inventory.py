#!/usr/bin/env python3
import io
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.dont_write_bytecode = True
from merge_parity_inventory import (
    ARITHMETIC_DENSITY, ASSETS, AXES, DIRECT_DENSITY, FLAGS, FLAT_WORLDGEN_DATAFIX,
    LEGACY_PROGRESS_DATAFIX, LEGACY_WORLDGEN_DATAFIX, LITERAL_TEXT, MAP_DATAFIX, NOISE_WORLDGEN_DATAFIX,
    POST_LAYOUT_FILEFIX, POWER_DENSITY, PROGRESS_DATAFIX, ROUNDING_DENSITY, SAVED_DATAFIX, SCOREBOARD_DATAFIX,
    SELECTOR_DENSITY, STRUCTURE_PALETTE_DATAFIX, SYSTEMS, UNARY_DENSITY, main, merge, single_platform_inventory,
)
from parity_inventory import Axis, VERSION, sha


class MergeInventoryTest(unittest.TestCase):
    probes = {"demo": {"probe_version": 1, "hashes": dict.fromkeys(("portable", "unix", "win"), "digest")}}
    scopes = {("demo", "portable"): SYSTEMS, ("demo", "unix"): {"linux"}, ("demo", "win"): {"windows"}}

    def report(self, system, overrides=None):
        axis = Axis()
        for (probe, ident), systems in self.scopes.items():
            status = (overrides or {}).get(ident, "match" if system in systems else "platform_excluded")
            axis.add(probe, ident, status)
        hello = {"os.arch": "amd64" if system == "linux" else "aarch64",
                 "java.vm.version": "21+1" if system == "linux" else "21+2", "config": "strict-math"}
        runtime = {**hello, "launcher_sha256": ("1" if system == "linux" else "2") * 64,
                   "options_env_sha256": "3" * 64}
        return {"schema_version": 1, "reference": {}, "platform": system.capitalize(),
                "replay_inputs": {"version": 2, "system": system, "java_tree_sha256": "a" * 64,
                                  "java_assets_sha256": dict.fromkeys(ASSETS), "java_runtime": runtime},
                "native_local_game_data": {"present": False}, "native_build_receipt_verified": True,
                "native_receipt_sha256": ("d" if system == "linux" else "e") * 64,
                "native_binary_sha256": ("b" if system == "linux" else "c") * 64,
                "java_adapter": {"adapter": "calcite-java", "game_version": VERSION, "probes": {"demo": 1},
                                 "about": hello},
                "native_adapter": {"adapter": "calcite", "game_version": VERSION, "probes": {"demo": 1}},
                "selected_probes": ["demo"], "selected_native_probes": ["demo"],
                "axes": {name: axis.report(3) for name in AXES}, **dict.fromkeys(FLAGS, False)}

    def merged(self, *reports):
        return merge(reports, {}, self.probes, self.scopes)["axes"]

    def test_exclusions_do_not_pass_without_the_other_system(self):
        for axis in self.merged(self.report("linux")).values():
            self.assertFalse(axis["full_match"])
            self.assertEqual(axis["totals"], {"match": 1, "unverified": 2})
            self.assertEqual(axis["by_platform"]["windows"], {"unverified": 2})
        for axis in self.merged(self.report("linux"), self.report("windows")).values():
            self.assertTrue(axis["full_match"])
            self.assertEqual(axis["totals"], {"match": 3})

    def test_single_platform_inventory_keeps_exact_counts_and_requires_complete_disjoint_shards(self):
        probes = {**self.probes, "world": {"probe_version": 1, "hashes": {"chunk": "digest"}}}
        scopes = {**self.scopes, ("world", "chunk"): SYSTEMS}

        def shard(selected):
            report = self.report("linux")
            report["java_adapter"]["probes"]["world"] = 1
            report["native_adapter"]["probes"]["world"] = 1
            report["selected_probes"] = report["selected_native_probes"] = [selected]
            axis = Axis()
            for (probe, case), systems in scopes.items():
                status = ("not_selected" if probe != selected else "platform_excluded" if "linux" not in systems
                          else "match" if probe == "demo" else "java_unimplemented")
                axis.add(probe, case, status)
            report["axes"] = {axis_name: axis.report(4) for axis_name in AXES}
            return report

        demo, world = shard("demo"), shard("world")
        result = single_platform_inventory([demo, world], {}, probes, scopes)
        self.assertEqual(result["selected_probes"], ["demo", "world"])
        self.assertFalse(result["server_parity_claim"])
        for axis in result["axes"].values():
            self.assertEqual(axis["totals"], {"match": 2, "java_unimplemented": 1, "platform_excluded": 1})
            self.assertFalse(axis["full_match"])
        with self.assertRaisesRegex(ValueError, "omit sealed probes"):
            single_platform_inventory([demo], {}, probes, scopes)
        with self.assertRaisesRegex(ValueError, "disjoint"):
            single_platform_inventory([demo, demo, world], {}, probes, scopes)
        wrong = dict(world, native_receipt_sha256="f" * 64)
        with self.assertRaisesRegex(ValueError, "different replay metadata"):
            single_platform_inventory([demo, wrong], {}, probes, scopes)

    def test_a_match_does_not_hide_a_same_platform_failure(self):
        for axis in self.merged(self.report("windows"), self.report("linux"),
                                self.report("linux", {"portable": "mismatch"})).values():
            self.assertFalse(axis["full_match"])
            self.assertEqual(axis["totals"], {"match": 2, "failed": 1})

    def test_an_unimplemented_case_stays_unverified(self):
        for axis in self.merged(self.report("linux"),
                                self.report("windows", {"portable": "java_unimplemented"})).values():
            self.assertEqual(axis["totals"], {"match": 2, "unverified": 1})

    def test_wrong_platform_match_and_in_platform_exclusion_are_invalid(self):
        for overrides in ({"win": "match"}, {"unix": "platform_excluded"}):
            with self.subTest(overrides=overrides), self.assertRaises(ValueError):
                self.merged(self.report("linux", overrides))

    def test_reports_require_same_artifact_and_real_native_evidence(self):
        linux, windows = self.report("linux"), self.report("windows")
        windows["replay_inputs"]["java_assets_sha256"]["vanilla_bundle"] = "1" * 64
        with self.assertRaisesRegex(ValueError, "different Java bytes, assets or options"):
            self.merged(linux, windows)
        linux["native_build_receipt_verified"] = False
        with self.assertRaisesRegex(ValueError, "verified native adapter"):
            self.merged(linux)

    def test_new_opt_in_options_do_not_merge_with_legacy_default_off(self):
        for flag in (LITERAL_TEXT, DIRECT_DENSITY, SAVED_DATAFIX, UNARY_DENSITY,
                     FLAT_WORLDGEN_DATAFIX, ARITHMETIC_DENSITY, ROUNDING_DENSITY, POWER_DENSITY,
                     SELECTOR_DENSITY, STRUCTURE_PALETTE_DATAFIX, PROGRESS_DATAFIX, LEGACY_PROGRESS_DATAFIX,
                     SCOREBOARD_DATAFIX, LEGACY_WORLDGEN_DATAFIX, NOISE_WORLDGEN_DATAFIX, MAP_DATAFIX, POST_LAYOUT_FILEFIX,
                     "explicit_noise_density_slice", "explicit_blended_density_slice",
                     "explicit_split_level_filefix_slice", "explicit_legacy_level_filefix_slice",
                     "explicit_directory_packs_slice"):
            with self.subTest(flag=flag):
                linux, windows = self.report("linux"), self.report("windows")
                windows[flag] = False
                self.assertTrue(self.merged(linux, windows)["original_calcite"]["full_match"])
                windows[flag] = True
                with self.assertRaisesRegex(ValueError, "different Java bytes, assets or options"):
                    self.merged(linux, windows)

    def test_native_shards_require_same_platform_binary_and_receipt(self):
        linux = self.report("linux")
        for key in ("native_binary_sha256", "native_receipt_sha256"):
            other = dict(linux, **{key: "f" * 64})
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, "identical verified"):
                self.merged(linux, other)

        legacy = dict(linux)
        del legacy["native_receipt_sha256"]
        windows = self.report("windows")
        self.assertTrue(self.merged(legacy, windows)["original_calcite"]["full_match"])
        for pair in ((legacy, linux), (linux, legacy), (legacy, legacy)):
            with self.assertRaisesRegex(ValueError, "identical verified"):
                self.merged(*pair)

    def test_merge_rejects_scope_mutation_after_reference_preflight(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            relative = "cases/demo/vectors.json"
            fixture = root / relative
            fixture.parent.mkdir(parents=True)
            original = b'{"probe":"demo","probe_version":1,"cases":[{"id":"portable","input":{}}]}'
            fixture.write_bytes(original.replace(b'"input":{}', b'"input":{},"system":"windows"'))
            manifest = {"fixture_files": {relative: sha(original)}}
            with patch("merge_parity_inventory.load_reference",
                       return_value=(manifest, self.probes, {}, "manifest")), \
                 patch("merge_parity_inventory.reference_description", return_value={}), \
                 patch("sys.argv", ["merge", "--upstream", str(root), "unused.json"]), \
                 patch("sys.stderr", new_callable=io.StringIO) as stderr:
                self.assertEqual(main(), 2)
                self.assertIn("sealed reference file differs", stderr.getvalue())

    def test_java_shards_need_same_observed_runtime_and_options_per_system(self):
        linux = self.report("linux")
        windows = self.report("windows")
        self.assertTrue(self.merged(linux, self.report("linux"), windows)["original_calcite"]["full_match"])
        for key, value in (("java.vm.version", "22"), ("config", "intrinsics"), ("os.arch", "aarch64"),
                           ("launcher_sha256", "4" * 64), ("options_env_sha256", "5" * 64)):
            other = self.report("linux")
            other["replay_inputs"]["java_runtime"][key] = value
            if key in other["java_adapter"]["about"]:
                other["java_adapter"]["about"][key] = value
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, "identical recorded Java runtimes"):
                self.merged(linux, other)

    def test_legacy_runtime_fingerprint_is_not_inferred_or_combined_on_same_system(self):
        linux = self.report("linux")
        legacy = self.report("linux")
        legacy["replay_inputs"]["version"] = 1
        del legacy["replay_inputs"]["java_runtime"]
        windows = self.report("windows")
        self.assertTrue(self.merged(legacy, windows)["original_calcite"]["full_match"])
        for pair in ((legacy, linux), (linux, legacy), (legacy, legacy)):
            with self.assertRaisesRegex(ValueError, "identical recorded Java runtimes"):
                self.merged(*pair)

    def test_recorded_runtime_must_agree_with_actual_java_hello(self):
        linux = self.report("linux")
        linux["java_adapter"]["about"]["java.vm.version"] = "new version"
        with self.assertRaisesRegex(ValueError, "invalid Java runtime fingerprint"):
            self.merged(linux)

    def test_missing_or_duplicate_case_ids_cannot_be_inferred_as_matches(self):
        report = self.report("linux", {"portable": "mismatch"})
        rows = report["axes"]["original_calcite"]["remaining_cases"]["demo"]
        rows["mismatch"] = ["win"]
        with self.assertRaisesRegex(ValueError, "duplicate or unknown case"):
            self.merged(report)
        rows["mismatch"] = []
        with self.assertRaisesRegex(ValueError, "status is not backed by cases"):
            self.merged(report)


if __name__ == "__main__":
    unittest.main()
