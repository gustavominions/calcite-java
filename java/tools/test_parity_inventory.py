#!/usr/bin/env python3
"""Check that missing or filtered cases and differing native output cannot inflate coverage."""
import io
import json
import os
import platform
import pathlib
import sys
import tempfile
import unittest
from unittest.mock import patch
from contextlib import contextmanager

sys.dont_write_bytecode = True
from parity_inventory import Axis, ReplayAdapterBatches, SweepProgress, annotate_divergences, checked_file, feature_shard_cases, java_launch_inputs, main, native_receipt_hash, sha, slice_match, sweep, verify_native_receipt
from score_oracle import digest
from oracle_unordered import sorted_registry_contents
from test_unordered_registry_nbt import compound, frame, entry, record


class InventoryTest(unittest.TestCase):
    def test_axes_distinguish_goldens_native_mismatch_and_absence(self):
        caseids = ("same", "native_difference", "vanilla_difference", "native_error", "unordered", "not_implemented")
        good = {"value": "abc"}
        bad = {"value": "xyz"}
        expected = {"demo": {"probe_version": 1, "hashes": dict.fromkeys(caseids, digest(good, []))},
                    "skipped": {"probe_version": 1, "hashes": {"skip-one": "def"}},
                    "missing": {"probe_version": 1, "hashes": {"never-present": "ghi"}}}
        case_map = {key: (1, {"input": {}, "unordered": key == "unordered"}) for key in caseids}
        case_map["never-present"] = (1, {"input": {}})

        def fake(proc, question, payloads):
            case = question["case"]
            if proc == "java":
                if case == "not_implemented":
                    return "unimplemented", "not ported", []
                return "ok", bad if case == "vanilla_difference" else good, []
            if case == "native_error":
                return "error", "no local bundle", []
            return "ok", bad if case in ("vanilla_difference", "native_difference") else good, []

        hello = {"probes": {"demo": 1}}
        with patch("parity_inventory.read_sealed_cases", return_value=case_map), patch("parity_inventory.invoke", side_effect=fake):
            gold, native = sweep(pathlib.Path("."), expected, {"demo", "missing"}, "java", hello,
                                 "native", hello, {"demo"}, fixture_files={})
        g, n = gold.report(8), native.report(8)
        self.assertEqual(g["totals"], {"match": 3, "mismatch": 1, "reference_error": 1,
                                       "java_unimplemented": 2, "not_selected": 1})
        self.assertEqual(n["totals"], {"match": 3, "mismatch": 1, "native_error": 1,
                                       "java_unimplemented": 2, "not_selected": 1})
        self.assertEqual(n["remaining_cases"]["demo"]["native_error"],
                         [{"case_id": "native_error", "reason": "no local bundle"}])
        self.assertFalse(g["full_match"])
        self.assertFalse(n["full_match"])
        self.assertFalse(slice_match(n, hello["probes"], {"demo"}, expected))

    def test_optional_progress_reports_classification_without_altering_either_axis(self):
        expected = {"demo": {"probe_version": 1, "hashes": {"first": "hash", "second": "hash"}},
                    "missing": {"probe_version": 1, "hashes": {"absent": "hash"}},
                    "skip": {"probe_version": 1, "hashes": {"excluded": "hash"}}}
        selected = {"demo", "missing"}
        cases = {key: (1, {"input": {}}) for key in ("first", "second", "absent")}
        stdout, progress_output = io.StringIO(), io.StringIO()
        times = iter((100, 100, 106, 108, 108, 108))
        progress = SweepProgress(expected, selected, progress_output, clock=lambda: next(times))
        hello = {"probes": {"demo": 1}}
        with patch("parity_inventory.read_sealed_cases", return_value=cases), \
                patch("parity_inventory.invoke", return_value=("unimplemented", "partial", [])), \
                patch("sys.stdout", stdout):
            old = sweep(pathlib.Path("."), expected, selected, "java", hello, None, None, set(), fixture_files={})
            new = sweep(pathlib.Path("."), expected, selected, "java", hello, None, None, set(), progress, fixture_files={})
        self.assertEqual([axis.report(4) for axis in old], [axis.report(4) for axis in new])
        self.assertEqual(stdout.getvalue(), "")
        self.assertEqual(progress_output.getvalue().splitlines(), [
            "parity: demo 0/2 started; selected 0/3 classified; 0.0s elapsed",
            "parity: demo 1/2 in progress; selected 1/3 classified; 6.0s elapsed",
            "parity: demo 2/2 finished; selected 2/3 classified; 8.0s elapsed",
            "parity: missing 0/1 started; selected 2/3 classified; 8.0s elapsed",
            "parity: missing 1/1 finished; selected 3/3 classified; 8.0s elapsed",
        ])

    def test_feature_case_shard_invokes_only_its_sealed_members(self):
        # Reversed fixture order does not change deterministic shard assignment.
        ids = ("c", "d", "a", "b")
        expected = {"features": {"probe_version": 1, "hashes": dict.fromkeys(ids, digest({}, []))}}
        chosen = feature_shard_cases(expected, {"index": 0, "count": 2})
        self.assertEqual(chosen, {"a", "c"})
        cases = {key: (1, {"input": {}, **({"system": "windows"} if key == "a" else {})}) for key in ids}
        hello = {"probes": {"features": 1}}
        selected = {"features"}
        trace = io.StringIO()
        progress = SweepProgress(expected, selected, trace, feature_cases=chosen)
        with patch("parity_inventory.platform.system", return_value="Linux"), \
                patch("parity_inventory.read_sealed_cases", return_value=cases), \
                patch("parity_inventory.invoke", return_value=("ok", {}, [])) as invoke:
            results = sweep(pathlib.Path("."), expected, selected, "java", hello, "native", hello,
                            selected, progress, fixture_files={}, feature_cases=chosen)
        self.assertEqual([call.args[1]["case"] for call in invoke.call_args_list], ["c", "c"])
        self.assertIn("selected 2/2 classified", trace.getvalue())
        for axis in results:
            self.assertEqual(axis.report(4)["totals"], {"match": 1, "platform_excluded": 1, "not_selected": 2})

    def test_feature_case_shard_rejects_invalid_metadata(self):
        expected = {"features": {"hashes": dict.fromkeys(("a", "b", "c"), "sealed")}}
        for shard in ({"index": 0, "count": 1}, {"index": 3, "count": 3}, {"index": -1, "count": 2},
                      {"index": False, "count": 2}, {"index": 0, "count": 4}, {"index": 0, "count": None}, {}):
            with self.subTest(shard=shard), self.assertRaisesRegex(ValueError, "invalid feature case shard"):
                feature_shard_cases(expected, shard)

    def test_platform_scope_applies_when_java_does_not_advertise_probe(self):
        with tempfile.TemporaryDirectory() as temp:
            root = pathlib.Path(temp)
            relative = "cases/demo/vectors.json"
            fixture = root / relative
            fixture.parent.mkdir(parents=True)
            cases = [{"id": "same-platform", "input": {}, "system": "linux"},
                     {"id": "other-platform", "input": {}, "system": "windows"},
                     {"id": "portable", "input": {}}]
            fixture.write_text(json.dumps({"probe": "demo", "probe_version": 2, "cases": cases}), encoding="utf-8")
            seals = {relative: sha(fixture.read_bytes())}
            expected = {"demo": {"probe_version": 2, "hashes": {case["id"]: "digest" for case in cases}}}
            for advertised in ({}, {"demo": 1}):
                with self.subTest(advertised=advertised), patch("parity_inventory.platform.system", return_value="Linux"), \
                        patch("parity_inventory.invoke") as invoke:
                    results = sweep(root, expected, {"demo"}, "java", {"probes": advertised},
                                    None, None, set(), fixture_files=seals)
                    for axis in results:
                        report = axis.report(3)
                        self.assertEqual(report["totals"], {"java_unimplemented": 2, "platform_excluded": 1})
                        self.assertEqual(report["remaining_cases"]["demo"]["platform_excluded"],
                                         [{"case_id": "other-platform", "reason": "windows"}])
                        self.assertFalse(report["full_match"])
                    invoke.assert_not_called()

    def test_scope_cannot_change_after_reference_preflight(self):
        with tempfile.TemporaryDirectory() as temp:
            root = pathlib.Path(temp)
            relative = "cases/demo/vectors.json"
            fixture = root / relative
            fixture.parent.mkdir(parents=True)
            good, bad = {"value": True}, {"value": False}
            cases = [{"id": "match", "input": {}}, {"id": "mismatch", "input": {}}]
            doc = {"probe": "demo", "probe_version": 1, "cases": cases}
            fixture.write_text(json.dumps(doc), encoding="utf-8")
            seals = {relative: sha(fixture.read_bytes())}
            checked_file(root, relative, seals[relative])
            expected = {"demo": {"probe_version": 1, "hashes": dict.fromkeys(
                ("match", "mismatch"), digest(good, []))}}
            hello = {"probes": {"demo": 1}}

            def run():
                return sweep(root, expected, {"demo"}, "java", hello, "native", hello, {"demo"},
                             fixture_files=seals)

            def fake(proc, req, _):
                return "ok", bad if proc == "java" and req["case"] == "mismatch" else good, []

            with patch("parity_inventory.invoke", side_effect=fake) as invoke:
                for axis in run():
                    result = axis.report(2)
                    self.assertEqual(result["totals"], {"match": 1, "mismatch": 1})
                    self.assertFalse(slice_match(result, hello["probes"], {"demo"}, expected, explicit=True))

                cases[1]["system"] = "windows" if platform.system() != "Windows" else "linux"
                fixture.write_text(json.dumps(doc), encoding="utf-8")
                invoke.reset_mock()
                with self.assertRaisesRegex(ValueError, "sealed reference file differs"):
                    run()
                invoke.assert_not_called()

    def test_batch_restarts_at_the_fixed_case_limit_with_same_hello(self):
        opened, closed = [], []
        @contextmanager
        def fake(argv, cwd, ident):
            proc = (ident, len(opened))
            opened.append(proc)
            try:
                yield proc, {"adapter": ident, "probes": {"structures": 2}}
            finally:
                closed.append(proc)
        with patch("parity_inventory.adapter", side_effect=fake):
            with ReplayAdapterBatches(["java"], ["native"], pathlib.Path("."), 2) as batch:
                first = batch.next_case()
                self.assertEqual(first, batch.next_case())
                second = batch.next_case()
                self.assertNotEqual(first, second)
                self.assertEqual(second, batch.next_case())
                self.assertEqual(len(opened), 4)
            self.assertCountEqual(opened, closed)

    def test_batch_changed_hello_cannot_silently_resume(self):
        yields = iter((2, 9))
        @contextmanager
        def fake(argv, cwd, ident):
            yield "java", {"adapter": ident, "probes": {"structures": next(yields)}}
        with patch("parity_inventory.adapter", side_effect=fake):
            with ReplayAdapterBatches(["java"], None, pathlib.Path("."), 1) as batch:
                batch.next_case()
                with self.assertRaisesRegex(ValueError, "restarted oracle Hello changed"):
                    batch.next_case()

    def test_batch_refuses_a_changed_pinned_native_executable(self):
        with tempfile.TemporaryDirectory() as temp:
            native = pathlib.Path(temp) / "native"
            native.write_bytes(b"pinned")
            @contextmanager
            def fake(argv, cwd, ident):
                yield ident, {"adapter": ident, "probes": {"structures": 2}}
            with patch("parity_inventory.adapter", side_effect=fake):
                with ReplayAdapterBatches(["java"], [str(native)], native.parent, 1, sha(b"pinned")) as batch:
                    self.assertEqual(batch.next_case(), ("calcite-java", "calcite"))
                    native.write_bytes(b"substitution")
                    with self.assertRaisesRegex(ValueError, "pinned native executable changed"):
                        batch.next_case()

    def test_vanilla_normalization_does_not_hide_native_byte_difference(self):
        null_name = entry(1, b"\xc0\x80", b"\x13")
        ascii_name = entry(1, b"z", b"\x03")
        java_unordered = frame(record(b"minecraft:test", 10, compound(null_name, ascii_name)))
        native_ordered = frame(record(b"minecraft:test", 10, compound(ascii_name, null_name)))
        expected = {"registries": {"probe_version": 2,
                   "hashes": {"compound": digest({}, [sorted_registry_contents(native_ordered)])}}}
        fixture = {"compound": (2, {"input": {}, "unordered": True})}
        hello = {"probes": {"registries": 2}}

        def fake(proc, request, payload):
            return "ok", {}, [java_unordered if proc == "java" else native_ordered]

        with patch("parity_inventory.read_sealed_cases", return_value=fixture), patch("parity_inventory.invoke", side_effect=fake):
            gold, native = sweep(pathlib.Path("."), expected, {"registries"}, "java", hello,
                                 "native", hello, {"registries"}, fixture_files={})
        self.assertTrue(gold.report(1)["full_match"])
        n = native.report(1)
        self.assertFalse(n["full_match"])
        self.assertEqual(n["totals"], {"mismatch": 1})
        self.assertEqual(n["remaining_cases"]["registries"]["mismatch"][0],
                         {"case_id": "compound", "expected": digest({}, [native_ordered]),
                          "observed": digest({}, [java_unordered])})

    def test_passing_slice_does_not_pass_full_denominator(self):
        axis = Axis()
        axis.add("demo", "a", "match")
        axis.add("another", "b", "not_selected")
        report = axis.report(2)
        expected = {"demo": {"probe_version": 1, "hashes": {"a": "digest"}}}
        self.assertTrue(slice_match(report, {"demo": 1}, {"demo"}, expected))
        self.assertFalse(report["full_match"])
        with self.assertRaises(ValueError):
            axis.report(3)

    def test_explicit_slice_cannot_skip_a_requested_probe(self):
        axis = Axis()
        axis.add("demo", "a", "match")
        axis.add("missing", "b", "java_unimplemented")
        report = axis.report(2)
        expected = {"demo": {"probe_version": 1, "hashes": {"a": "digest"}},
                    "missing": {"probe_version": 2, "hashes": {"b": "digest"}}}
        for hello in ({"demo": 1}, {"demo": 1, "missing": 1}):
            with self.subTest(hello=hello):
                self.assertTrue(slice_match(report, hello, set(expected), expected))
                self.assertFalse(slice_match(report, hello, set(expected), expected, explicit=True))
                self.assertTrue(slice_match(report, hello, {"demo"}, expected, explicit=True))

    def test_platform_exclusion_only_changes_slice_not_full_denominator(self):
        axis = Axis()
        axis.add("allow_list", "linux", "match")
        axis.add("allow_list", "windows", "platform_excluded", reason="windows")
        report = axis.report(2)
        expected = {"allow_list": {"probe_version": 1, "hashes": {"linux": "a", "windows": "b"}}}
        self.assertTrue(slice_match(report, {"allow_list": 1}, {"allow_list"}, expected))
        self.assertFalse(report["full_match"])
        zero = Axis()
        zero.add("allow_list", "linux", "platform_excluded")
        zero.add("allow_list", "windows", "platform_excluded")
        self.assertFalse(slice_match(zero.report(2), {"allow_list": 1}, {"allow_list"}, expected))

    def test_sealed_file_detects_fixture_replacement(self):
        with tempfile.TemporaryDirectory() as temp:
            directory = pathlib.Path(temp)
            fixture = directory / "fixture.json"
            fixture.write_bytes(b"original")
            pin = sha(b"original")
            self.assertEqual(checked_file(directory, "fixture.json", pin), b"original")
            fixture.write_bytes(b"replaced")
            with self.assertRaisesRegex(ValueError, "sealed reference file differs"):
                checked_file(directory, "fixture.json", pin)

    def test_upstream_difference_annotation_never_turns_a_mismatch_into_a_match(self):
        golden = Axis()
        golden.add("nbt", "deep", "mismatch", expected="vanilla", observed="original")
        original = Axis()
        original.add("nbt", "deep", "match")
        rows = [{"probe": "nbt", "case_id": "deep", "native_sha256": "original", "vanilla_sha256": "vanilla",
                 "source": "rig/differences/snbt-depth.md", "reason": "distinct upstream rule"}]
        g, n = golden.report(1), original.report(1)
        self.assertEqual(annotate_divergences(g, n, rows, False), [])
        self.assertEqual(annotate_divergences(g, n, [{**rows[0], "native_sha256": "different"}], True), [])
        self.assertEqual(len(annotate_divergences(g, n, rows, True)), 1)
        self.assertEqual(g["totals"], {"mismatch": 1})
        self.assertFalse(g["full_match"])
        self.assertFalse(slice_match(g, {"nbt": 1}, {"nbt"}, {"nbt": {"probe_version": 1, "hashes": {"deep": "vanilla"}}}))
        failing = Axis()
        failing.add("nbt", "other", "match")
        failing.add("nbt", "deep", "native_error", reason="unverifiable native output")
        self.assertEqual(annotate_divergences(g, failing.report(2), rows, True), [])

    def test_recorded_launcher_inputs_only_cover_selected_file_and_clean_option_env(self):
        with tempfile.TemporaryDirectory() as temp:
            root = pathlib.Path(temp)
            launcher = root / "launcher"
            launcher.write_bytes(b"launch stable")
            with patch.dict(os.environ, {"UNRELATED": "hidden"}, clear=True):
                path, profile = java_launch_inputs("./launcher", root)
                self.assertEqual(pathlib.Path(path), launcher)
                self.assertEqual(profile["launcher_sha256"], sha(b"launch stable"))
                _, isolated = java_launch_inputs("./launcher", root, True)
                self.assertEqual(isolated, {**profile, "perfdata_disabled": True})
                os.environ["UNRELATED"] = "not-fingerprinted"
                self.assertEqual(java_launch_inputs("./launcher", root), (path, profile))
                os.environ["JAVA_TOOL_OPTIONS"] = ""
                self.assertNotEqual(java_launch_inputs("./launcher", root)[1]["options_env_sha256"],
                                    profile["options_env_sha256"])
                for key in ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"):
                    os.environ[key] = "sensitive-options"
                    with self.subTest(key=key), self.assertRaisesRegex(ValueError, "unset or empty") as refusal:
                        java_launch_inputs("./launcher", root)
                    self.assertNotIn("sensitive-options", str(refusal.exception))
                    del os.environ[key]

    def test_inventory_cannot_record_changed_native_game_data(self):
        with tempfile.TemporaryDirectory() as temp:
            root = pathlib.Path(temp)
            bundle = root / "native-data.jar"
            native = root / "native"
            native.write_bytes(b"dummy binary, never executed")
            manifest = {"recorded_cases": 0, "source_commit": "pinned", "config": "strict",
                        "optional_game_data": {"path": bundle.name, "sha1": "fixture",
                                               "sha256": sha(b"pinned fixture")}, "fixture_files": {}}
            before = {"probes": {}}

            @contextmanager
            def adapter(*args):
                yield None, before

            for action in ("remove", "replace", "introduce", "keep"):
                with self.subTest(action=action):
                    bundle.unlink(missing_ok=True)
                    if action != "introduce":
                        bundle.write_bytes(b"pinned fixture")
                    report = root / f"{action}.json"

                    def sweep_fixture(*args, **kwargs):
                        if action == "remove":
                            bundle.unlink()
                        if action == "replace":
                            bundle.write_bytes(b"other")
                        if action == "introduce":
                            bundle.write_bytes(b"pinned fixture")
                        return Axis(), Axis()

                    argv = ["parity_inventory", "--upstream", str(root), "--native-adapter", str(native),
                            "--gate", "observe", "--report", str(report)]
                    with patch.object(sys, "argv", argv), patch("sys.stdout", io.StringIO()), \
                            patch("sys.stderr", io.StringIO()) as stderr, \
                            patch("parity_inventory.load_reference", return_value=(manifest, {}, 0, "pin")), \
                            patch("parity_inventory.adapter", side_effect=adapter), \
                            patch("parity_inventory.sweep", side_effect=sweep_fixture):
                        status = main()
                    if action == "keep":
                        self.assertEqual(status, 0)
                        self.assertTrue(json.loads(report.read_text())["native_local_game_data"]["present"])
                    else:
                        self.assertEqual(status, 2)
                        self.assertIn("local game data", stderr.getvalue())
                        self.assertFalse(report.exists())

    def test_receipt_cannot_be_applied_to_a_mutated_binary(self):
        with tempfile.TemporaryDirectory() as temp:
            folder = pathlib.Path(temp)
            receipt = folder / "adapter.json"
            binpath = folder / "bin"
            binpath.write_bytes(b"actual")
            receipt.write_text(json.dumps({"source_commit": "s", "calx_commit": "c", "release": True,
                "target": "src/rig/adapter.calx", "binary_sha256": sha(b"actual")}))
            m = {"source_commit": "s", "calx_commit": "c"}
            self.assertTrue(verify_native_receipt(receipt, binpath, m))
            self.assertEqual(native_receipt_hash(receipt, binpath, m), sha(receipt.read_bytes()))
            self.assertIsNone(native_receipt_hash(None, binpath, m))
            binpath.write_bytes(b"replaced")
            with self.assertRaisesRegex(ValueError, "native receipt binary hash differs"):
                verify_native_receipt(receipt, binpath, m)


if __name__ == "__main__":
    unittest.main()
