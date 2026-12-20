#!/usr/bin/env python3
"""Replay the sealed Windows-specific cases on native Windows."""
import argparse
from collections import Counter
import json
import os
from pathlib import Path
import platform
import subprocess
import sys

sys.dont_write_bytecode = True
from parity_inventory import read_sealed_cases
from merge_parity_inventory import SYSTEMS, merge
from parity_inventory import reference_description
from reference_profiles import add_reference_argument, load_reference, require

PROBES = ("allow_list", "packs")
WINDOWS_CASES = {"allow_list": 381, "packs": 4}
AXES = ("original_calcite", "vanilla_goldens")


def windows_cases(upstream, manifest, expected):
    result = {}
    for probe in PROBES:
        sealed = expected[probe]
        cases = read_sealed_cases(upstream, probe, manifest["fixture_files"])
        result[probe] = {ident for ident in sealed["hashes"]
                         if cases[ident][1].get("system") == "windows"}
    require({probe: len(ids) for probe, ids in result.items()} == WINDOWS_CASES,
            "the pinned Windows case inventory differs from the expected 381 + 4 cases")
    return result


def windows_results(report, cases):
    require(report["replay_inputs"]["system"] == "windows"
            and report["platform"].lower().startswith("windows"), "report is not from Windows")
    require(report["native_build_receipt_verified"] is True and report.get("native_receipt_sha256"),
            "report lacks a verified native receipt")
    require(set(report["selected_probes"]) == set(PROBES)
            and set(report["selected_native_probes"]) == set(PROBES), "unexpected selected probes")
    require(report["native_local_game_data"]["present"] is True,
            "the native packs adapter needs the pinned bundle in the upstream checkout")
    result, gaps = {}, {}
    for axis in AXES:
        rows = report["axes"][axis]
        result[axis] = {}
        gaps[axis] = {}
        for probe, ids in cases.items():
            omitted = {}
            for status, entries in rows["remaining_cases"].get(probe, {}).items():
                for entry in entries:
                    ident = entry if isinstance(entry, str) else entry["case_id"]
                    require(ident not in omitted, f"duplicate case in {probe}: {ident}")
                    omitted[ident] = status
            result[axis][probe] = dict(Counter(omitted.get(ident, "match") for ident in ids))
            gaps[axis][probe] = {ident: omitted[ident] for ident in sorted(ids) if ident in omitted}
    return result, gaps


def summarize(report, cases):
    return windows_results(report, cases)[0]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    add_reference_argument(parser)
    parser.add_argument("--upstream", type=Path, required=True)
    parser.add_argument("--classes", type=Path, required=True)
    parser.add_argument("--java", default="java")
    parser.add_argument("--native-adapter", type=Path, required=True)
    parser.add_argument("--native-receipt", type=Path, required=True)
    parser.add_argument("--vanilla-bundle", type=Path, required=True)
    parser.add_argument("--report", type=Path, required=True)
    args = parser.parse_args()
    try:
        require(os.name == "nt" and platform.system() == "Windows",
                "run this gate with native Windows Python, Java and the native Windows adapter")
        manifest, expected, quarantine, identity = load_reference(args.upstream, args.reference)
        cases = windows_cases(args.upstream, manifest, expected)
        bundle = args.upstream / manifest["optional_game_data"]["path"]
        require(bundle.is_file(), f"place the pinned official bundle at {bundle} for the native adapter")
        # The inventory verifies the native bundle and the Java adapter verifies the explicit bundle.
        args.report.parent.mkdir(parents=True, exist_ok=True)
        command = [sys.executable, str(Path(__file__).with_name("parity_inventory.py")),
                   "--reference", args.reference, "--upstream", str(args.upstream.resolve()),
                   "--classes", str(args.classes.resolve()), "--java", args.java,
                   "--native-adapter", str(args.native_adapter.resolve()),
                   "--native-receipt", str(args.native_receipt.resolve()),
                   "--vanilla-bundle", str(args.vanilla_bundle.resolve()), "--packs-directory-slice",
                   "--record-replay-inputs", "--gate", "observe", "--progress",
                   "--report", str(args.report.resolve())]
        for probe in PROBES:
            command.extend(("--probe", probe))
        subprocess.run(command, check=True)
        report = json.loads(args.report.read_text(encoding="utf-8"))
        scopes = {}
        for probe, sealed in expected.items():
            fixtures = read_sealed_cases(args.upstream, probe, manifest["fixture_files"])
            for ident in sealed["hashes"]:
                system = fixtures[ident][1].get("system")
                require(system is None or system in SYSTEMS, f"unsupported platform: {system}")
                scopes[probe, ident] = SYSTEMS if system is None else {system}
        # Reject inconsistent case accounting and fingerprints before interpreting
        # absent entries in remaining_cases as matches.
        merge([report], reference_description(manifest, expected, quarantine, identity), expected, scopes)
        summary, gaps = windows_results(report, cases)
        print(json.dumps({"windows_cases": WINDOWS_CASES, "results": summary, "gaps": gaps}, indent=2))
        # Portable cases in the same report remain available for the cross-platform gate.
        return 0 if all(summary[axis][probe] == {"match": WINDOWS_CASES[probe]}
                        for axis in AXES for probe in PROBES) else 1
    except (OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError) as exc:
        print(f"Windows parity gate error: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
