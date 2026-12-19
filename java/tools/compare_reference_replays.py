#!/usr/bin/env python3
"""Summarize independently validated replay evidence for both pinned revisions."""
import argparse
import gzip
import json
from pathlib import Path
import sys

sys.dont_write_bytecode = True
from merge_parity_inventory import AXES, SYSTEMS, merge
from parity_inventory import read_sealed_cases, reference_description
from reference_profiles import load_reference, require


def read_reports(paths):
    for path in paths:
        opener = gzip.open if path.suffix == ".gz" else open
        with opener(path, "rt", encoding="utf-8") as stream:
            yield json.load(stream)


def summarize(upstream, profile, paths):
    manifest, expected, quarantine, identity = load_reference(upstream, profile)
    reference = reference_description(manifest, expected, quarantine, identity)
    scopes = {}
    for probe, sealed in expected.items():
        cases = read_sealed_cases(upstream, probe, manifest["fixture_files"])
        for ident in sealed["hashes"]:
            system = cases[ident][1].get("system")
            require(system is None or system in SYSTEMS, "unsupported case platform")
            scopes[probe, ident] = SYSTEMS if system is None else {system}
    result = merge(read_reports(paths), reference, expected, scopes)
    return {"reference": reference, "systems_with_reports": result["systems_with_reports"],
            "replay_inputs": result["replay_inputs"], "axes": result["axes"]}


def compare(profiles):
    """Keep evidence separate; identify shared Java inputs without combining matches."""
    old, new = profiles["baseline"], profiles["faf2c24c"]
    a, b = old["replay_inputs"], new["replay_inputs"]
    common = set(old["systems_with_reports"]) & set(new["systems_with_reports"])
    same_inputs = all(a[key] == b[key] for key in
                      ("java_tree_sha256", "java_assets_sha256", "native_local_game_data"))
    per_system = {}
    for system in sorted(common):
        runtime_a = a["java_runtime_by_system"].get(system)
        runtime_b = b["java_runtime_by_system"].get(system)
        per_system[system] = bool(runtime_a is not None and runtime_a == runtime_b
                                  and a["options_by_system"][system] == b["options_by_system"][system])
    return {"schema_version": 1, "profiles": profiles,
            "same_java_inputs": same_inputs, "same_runtime_and_options_by_shared_system": per_system,
            "server_parity_claim": False}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("baseline", "synced"):
        parser.add_argument(f"--{name}-upstream", type=Path, required=True)
        parser.add_argument(f"--{name}-report", type=Path, nargs="+", required=True)
    parser.add_argument("--gate", choices=("observe", "native-full", "vanilla-full"), default="observe")
    args = parser.parse_args()
    try:
        profiles = {
            "baseline": summarize(args.baseline_upstream, "baseline", args.baseline_report),
            "faf2c24c": summarize(args.synced_upstream, "faf2c24c", args.synced_report),
        }
        result = compare(profiles)
        print(json.dumps(result, indent=2, sort_keys=True))
        if args.gate == "observe":
            return 0
        axis = next(axis for axis, label in AXES.items() if args.gate == f"{label}-full")
        return 0 if all(p["axes"][axis]["full_match"] for p in profiles.values()) else 1
    except (OSError, ValueError, KeyError, TypeError, EOFError) as exc:
        print(f"reference comparison error: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
