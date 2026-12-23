#!/usr/bin/env python3
from copy import deepcopy
import io
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.dont_write_bytecode = True
from merge_parity_inventory import (
    ARITHMETIC_DENSITY, ASSETS, AXES, DIRECT_DENSITY, FLAGS, FLAT_WORLDGEN_DATAFIX,
    LEGACY_PROGRESS_DATAFIX, LEGACY_WORLDGEN_DATAFIX, WORLD_FOLDER, FILEFIX_FLAGS, LITERAL_TEXT, MAP_DATAFIX, NOISE_WORLDGEN_DATAFIX,
    POST_LAYOUT_FILEFIX, POWER_DENSITY, PROGRESS_DATAFIX, ROUNDING_DENSITY, SAVED_DATAFIX, SCOREBOARD_DATAFIX,
    SELECTOR_DENSITY, STRUCTURE_PALETTE_DATAFIX, SYSTEMS, UNARY_DENSITY, main, merge, single_platform_inventory,
    threshold_result,
)
from parity_inventory import Axis, CALX_TEXT, FEATURE_SHARD, VERSION, feature_shard_cases, sha


class MergeInventoryTest(unittest.TestCase):
    def test_threshold_uses_sealed_denominator_and_integer_rounding(self):
        self.assertEqual(threshold_result(85116, 85976)["additional_matches_needed"], 1)
        self.assertFalse(threshold_result(85116, 85976)["met"])
        self.assertTrue(threshold_result(85117, 85976)["met"])
        self.assertEqual(threshold_result(1, 1)["required_matches"], 1)
        with self.assertRaises(ValueError):
            threshold_result(0, 0)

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

    shard_probes = {**probes, "structures": {"probe_version": 1, "hashes": {"chunk": "digest"}}}
    shard_scopes = {**scopes, ("structures", "chunk"): SYSTEMS}

    def shard(self, selected, system="linux", structures_status="java_unimplemented"):
        report = self.report(system)
        report["java_adapter"]["probes"]["structures"] = 1
        report["native_adapter"]["probes"]["structures"] = 1
        report["selected_probes"] = report["selected_native_probes"] = [selected]
        axis = Axis()
        for (probe, case), systems in self.shard_scopes.items():
            status = ("not_selected" if probe != selected else "platform_excluded" if system not in systems
                      else "match" if probe == "demo" else structures_status)
            axis.add(probe, case, status)
        report["axes"] = {axis_name: axis.report(4) for axis_name in AXES}
        return report

    def test_single_platform_inventory_keeps_exact_counts_and_requires_complete_disjoint_shards(self):
        demo, structures = self.shard("demo"), self.shard("structures")
        structures["cases_per_adapter_session"] = 8
        args = ({}, self.shard_probes, self.shard_scopes)
        result = single_platform_inventory([demo, structures], *args)
        self.assertEqual(result["selected_probes"], ["demo", "structures"])
        self.assertEqual(result["cases_per_adapter_session"], 8)
        self.assertFalse(result["server_parity_claim"])
        for axis in result["axes"].values():
            self.assertEqual(axis["totals"], {"match": 2, "java_unimplemented": 1, "platform_excluded": 1})
            self.assertFalse(axis["full_match"])
        with self.assertRaisesRegex(ValueError, "omit sealed probes"):
            single_platform_inventory([demo], *args)
        with self.assertRaisesRegex(ValueError, "disjoint"):
            single_platform_inventory([demo, demo, structures], *args)
        wrong = dict(structures, native_receipt_sha256="f" * 64)
        with self.assertRaisesRegex(ValueError, "different replay metadata"):
            single_platform_inventory([demo, wrong], *args)

    def feature_fixture(self, system="linux", failures=False):
        ids = ("bee", "alder", "cedar", "dogwood")
        probes = {**self.shard_probes, "features": {"probe_version": 1, "hashes": dict.fromkeys(ids, "digest")}}
        scopes = {**self.shard_scopes, **{("features", case): owners for case, owners in
                   zip(ids, ({"linux"}, SYSTEMS, {"windows"}, SYSTEMS))}}

        def report(probe, index=None):
            doc = self.shard("demo", system)
            for adapter in ("java_adapter", "native_adapter"):
                doc[adapter]["probes"]["features"] = 1
            doc["selected_probes"] = doc["selected_native_probes"] = [probe]
            axis = Axis()
            if index is not None:
                doc["requested_gate"] = "observe"
                doc[FEATURE_SHARD] = {"index": index, "count": 2}
                chosen = feature_shard_cases(probes, doc[FEATURE_SHARD])
            else:
                chosen = probes[probe]["hashes"]
            for (name, ident), owners in scopes.items():
                status = "not_selected"
                if name == probe and ident in chosen:
                    status = "platform_excluded" if system not in owners else "match"
                    if failures and ident == "dogwood":
                        status = "mismatch"
                axis.add(name, ident, status)
            doc["axes"] = {name: axis.report(len(scopes)) for name in AXES}
            return doc

        return ({}, probes, scopes), [report("demo"), report("structures"),
                                     report("features", 0), report("features", 1)]

    def test_feature_case_shards_cover_host_platforms_and_keep_mismatches(self):
        args, shards = self.feature_fixture(failures=True)
        for result in single_platform_inventory(shards, *args)["axes"].values():
            self.assertEqual(result["by_probe"]["features"], {"match": 2, "platform_excluded": 1, "mismatch": 1})
            self.assertEqual(result["remaining_cases"]["features"], {"platform_excluded": ["cedar"], "mismatch": ["dogwood"]})
        _, linux = self.feature_fixture()
        _, windows = self.feature_fixture("windows")
        whole = merge([single_platform_inventory(linux[::-1], *args), single_platform_inventory(windows, *args)], *args)
        self.assertTrue(all(axis["full_match"] for axis in whole["axes"].values()))
        with self.assertRaisesRegex(ValueError, "complete host inventory"):
            merge(shards, *args)

    def test_feature_case_shards_keep_a_real_host_label_and_recalculate_gates(self):
        args, shards = self.feature_fixture()
        for i, report in enumerate(shards):
            report["platform"] = f"Linux-runner-{i}"
            report["gates"] = {"observe": True, "native-full": i % 2 == 0}
        full = single_platform_inventory(shards, *args)
        self.assertEqual(full["platform"], "Linux-runner-0")
        self.assertEqual(full["gates"], {"observe": True})
        bad = deepcopy(shards)
        bad[-1]["platform"] = "Windows-other-host"
        with self.assertRaisesRegex(ValueError, "inconsistent report platform"):
            single_platform_inventory(bad, *args)
        bad = deepcopy(shards)
        bad[-1]["requested_gate"] = "native-full"
        with self.assertRaisesRegex(ValueError, "invalid feature case shard replay profile"):
            single_platform_inventory(bad, *args)

    def test_feature_case_shards_reject_missing_duplicate_corrupt_or_incompatible_reports(self):
        args, shards = self.feature_fixture()
        with self.assertRaisesRegex(ValueError, "missing feature case shard"):
            single_platform_inventory(shards[:-1], *args)
        with self.assertRaisesRegex(ValueError, "duplicate feature case shard"):
            single_platform_inventory([*shards, shards[-1]], *args)

        bad = deepcopy(shards)
        # Same counts, but substituting a selected case for an unselected case falsely claims a match.
        for axis in bad[-1]["axes"].values():
            axis["remaining_cases"]["features"]["not_selected"][0] = "bee"
        with self.assertRaisesRegex(ValueError, "invalid selection status"):
            single_platform_inventory(bad, *args)

        bad = deepcopy(shards)
        for axis in bad[-1]["axes"].values():
            axis["remaining_cases"]["features"]["not_selected"].pop()
        with self.assertRaisesRegex(ValueError, "status is not backed by cases"):
            single_platform_inventory(bad, *args)

        for field, value in (("native_receipt_sha256", "f" * 64), ("explicit_stock_items_slice", True)):
            bad = deepcopy(shards)
            bad[-1][field] = value
            with self.assertRaisesRegex(ValueError, "different replay metadata"):
                single_platform_inventory(bad, *args)

    def test_cross_platform_gate_requires_compatible_structures_batching(self):
        args = ({}, self.shard_probes, self.shard_scopes)
        linux_demo = self.shard("demo")
        windows_demo = self.shard("demo", "windows")
        linux_structures = self.shard("structures", structures_status="match")
        windows_structures = self.shard("structures", "windows", "match")
        linux_structures["cases_per_adapter_session"] = 8
        with self.assertRaisesRegex(ValueError, "different structures session sizes"):
            merge([linux_demo, linux_structures, windows_demo, windows_structures], *args)
        # The two merged inventories must keep the batching profile, too.
        linux = single_platform_inventory([linux_demo, linux_structures], *args)
        windows = single_platform_inventory([windows_demo, windows_structures], *args)
        for report in (windows, dict(windows, cases_per_adapter_session=16)):
            with self.assertRaisesRegex(ValueError, "different structures session sizes"):
                merge([linux, report], *args)
        windows_structures["cases_per_adapter_session"] = 8
        windows = single_platform_inventory([windows_structures, windows_demo], *args)
        result = merge([linux, windows], *args)
        self.assertTrue(all(axis["full_match"] for axis in result["axes"].values()))
        self.assertEqual(result["replay_inputs"]["cases_per_adapter_session"], 8)

    def test_batching_metadata_requires_structures_and_a_valid_integer_size(self):
        args = ({}, self.shard_probes, self.shard_scopes)
        invalid = [("demo", 8)] + [("structures", size) for size in (None, True, 0, 10001, "8")]
        for probe, size in invalid:
            report = dict(self.shard(probe), cases_per_adapter_session=size)
            with self.subTest(probe=probe, size=size):
                with self.assertRaisesRegex(ValueError, "invalid structures session size"):
                    merge([report], *args)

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
                     SCOREBOARD_DATAFIX, LEGACY_WORLDGEN_DATAFIX, NOISE_WORLDGEN_DATAFIX, MAP_DATAFIX,
                     "explicit_noise_density_slice", "explicit_blended_density_slice",
                     "explicit_directory_packs_slice"):
            with self.subTest(flag=flag):
                linux, windows = self.report("linux"), self.report("windows")
                windows[flag] = False
                self.assertTrue(self.merged(linux, windows)["original_calcite"]["full_match"])
                windows[flag] = True
                with self.assertRaisesRegex(ValueError, "different Java bytes, assets or options"):
                    self.merged(linux, windows)

    def test_calx_text_requires_matching_bundle_and_hello_and_keeps_profiles_separate(self):
        linux, windows = self.report("linux"), self.report("windows")
        for report in (linux, windows):
            report[LITERAL_TEXT] = True
            report["java_adapter"]["probes"]["text"] = 1
            report["replay_inputs"]["java_assets_sha256"]["vanilla_bundle"] = "f" * 64
        linux[CALX_TEXT] = True
        with self.assertRaisesRegex(ValueError, "lacks a matching Hello"):
            self.merged(linux, windows)
        linux["java_adapter"]["about"]["text_json"] = "calx-utf8"
        with self.assertRaisesRegex(ValueError, "different Java bytes, assets or options"):
            self.merged(linux, windows)
        windows[CALX_TEXT] = True
        windows["java_adapter"]["about"]["text_json"] = "calx-utf8"
        merged = merge([linux, windows], {}, self.probes, self.scopes)
        self.assertTrue(merged["replay_inputs"]["options"][CALX_TEXT])
        windows["replay_inputs"]["java_assets_sha256"]["vanilla_bundle"] = None
        with self.assertRaisesRegex(ValueError, "lacks a matching Hello"):
            self.merged(linux, windows)
        linux.pop(CALX_TEXT)
        with self.assertRaisesRegex(ValueError, "lacks a matching Hello"):
            self.merged(linux)

    def test_storage_profiles_require_evidence_and_consistent_options(self):
        for flag in (WORLD_FOLDER, *sorted(FILEFIX_FLAGS)):
            with self.subTest(flag=flag):
                name, version = ("world_folder", 6) if flag == WORLD_FOLDER else ("filefix", 3)
                linux, windows = self.report("linux"), self.report("windows")
                linux[flag] = True
                result = merge([linux, windows], {}, self.probes, self.scopes)
                self.assertTrue(result["replay_inputs"]["options_by_system"]["linux"][flag])
                self.assertFalse(result["replay_inputs"]["options_by_system"]["windows"][flag])
                windows[flag] = True
                with self.assertRaisesRegex(ValueError, "lacks a matching Hello"):
                    self.merged(linux, windows)
                windows["java_adapter"]["probes"][name] = version
                self.assertTrue(self.merged(windows, linux)["original_calcite"]["full_match"])
                with self.assertRaisesRegex(ValueError, "storage replay options differ"):
                    self.merged(self.report("linux"), windows)
                with self.assertRaisesRegex(ValueError, "different Java bytes, assets or options"):
                    self.merged(windows, self.report("windows"))
                if flag in FILEFIX_FLAGS:
                    linux[next(other for other in FILEFIX_FLAGS if other != flag)] = True
                    with self.assertRaisesRegex(ValueError, "storage replay options differ"):
                        self.merged(windows, linux)

    def test_native_shards_require_same_platform_binary_and_receipt(self):
        linux = self.report("linux")
        for key in ("native_binary_sha256", "native_receipt_sha256"):
            other = dict(linux, **{key: "f" * 64})
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, "identical verified"):
                self.merged(linux, other)

        legacy = dict(linux)
        del legacy["native_receipt_sha256"]
        windows = self.report("windows")
        for pair in ((legacy, windows), (legacy, linux), (linux, legacy), (legacy, legacy)):
            with self.assertRaisesRegex(ValueError, "verified native build lacks a receipt fingerprint"):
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
                           ("launcher_sha256", "4" * 64), ("options_env_sha256", "5" * 64),
                           ("perfdata_disabled", True)):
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
