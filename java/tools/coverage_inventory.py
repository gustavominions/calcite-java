#!/usr/bin/env python3
"""Export per-case coverage from sealed references and validated replay reports."""
import argparse
from collections import Counter, defaultdict
import hashlib
import json
from pathlib import Path
import sys

sys.dont_write_bytecode = True
from compare_reference_replays import read_reports
from merge_parity_inventory import AXES, SYSTEMS, case_results, merge
from parity_inventory import read_sealed_cases, reference_description
from reference_profiles import add_reference_argument, load_reference, require

# These probes exercise NBT or data migration. Other probes may also contain NBT.
NBT_PROBES = {"nbt", "chunk_nbt", "datafix", "filefix", "block_entity"}
SEALED_PROBE_COUNT = 40
SEALED_CASE_COUNT = 85976


def file_sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def case_state(claims):
    if claims == {"match"}:
        return "match"
    if claims:
        return "pending" if claims <= {"java_unimplemented", "native_unimplemented", "comparison_unsupported"} else "failed"
    return "unverified"


def gate_passes(totals, gate):
    """A gate passes only when every applicable case has consistent evidence."""
    if gate == "observe":
        return True
    axes = list(AXES) if gate == "both-full" else [next(axis for axis, name in AXES.items()
                                                        if gate == f"{name}-full")]
    return all(sum(totals[axis].values()) > 0
               and totals[axis].get("match", 0) == sum(totals[axis].values()) for axis in axes)


def inventory(upstream, profile, paths, output):
    manifest, expected, quarantine, identity = load_reference(upstream, profile)
    require(len(expected) == SEALED_PROBE_COUNT and manifest["recorded_cases"] == SEALED_CASE_COUNT,
            "sealed corpus differs from the 40-probe, 85,976-case inventory")
    reference = reference_description(manifest, expected, quarantine, identity)
    scopes = {}
    for probe, sealed in expected.items():
        cases = read_sealed_cases(upstream, probe, manifest["fixture_files"])
        for ident in sealed["hashes"]:
            system = cases[ident][1].get("system")
            require(system is None or system in SYSTEMS, f"unsupported platform: {system}")
            scopes[probe, ident] = SYSTEMS if system is None else {system}

    evidence = {axis: defaultdict(set) for axis in AXES}
    receipts = []
    sources = defaultdict(list)
    replay = None
    if paths:
        reports = list(read_reports(paths))
        # Validate reference, case accounting, fingerprints and platform compatibility first.
        replay = merge(reports, reference, expected, scopes)["replay_inputs"]
        for path, report in zip(paths, reports):
            system = report["replay_inputs"]["system"]
            receipt_id = len(receipts)
            receipts.append({"file": str(path), "sha256": file_sha256(path), "system": system,
                             "selected_probes": report["selected_probes"]})
            for axis in AXES:
                for key, status in case_results(report, axis, expected, scopes, system):
                    evidence[axis][key, system].add(status)
                    sources[axis, key, system].append(receipt_id)

    totals = {axis: Counter() for axis in AXES}
    by_group = {axis: defaultdict(Counter) for axis in AXES}
    by_platform = {axis: {system: Counter() for system in sorted(SYSTEMS)} for axis in AXES}
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open("w", encoding="utf-8", newline="\n") as stream:
        for (probe, ident), systems in sorted(scopes.items()):
            row = {"probe": probe, "case_id": ident, "probe_version": expected[probe]["probe_version"],
                   "vanilla_sha256": expected[probe]["hashes"][ident],
                   "applicable_systems": sorted(systems), "nbt_or_migration_probe": probe in NBT_PROBES,
                   "windows_specific": systems == {"windows"}, "axes": {}}
            for axis in AXES:
                per_system = {}
                for system in sorted(systems):
                    claims = evidence[axis].get(((probe, ident), system), set())
                    per_system[system] = {"state": case_state(claims), "observed": sorted(claims),
                                          "receipt_indices": sources.get((axis, (probe, ident), system), [])}
                    by_platform[axis][system][per_system[system]["state"]] += 1
                states = {entry["state"] for entry in per_system.values()}
                state = ("failed" if "failed" in states else "pending" if "pending" in states
                         else "unverified" if "unverified" in states else "match")
                row["axes"][axis] = {"state": state, "by_system": per_system}
                totals[axis][state] += 1
                by_group[axis][probe][state] += 1
                if probe in NBT_PROBES:
                    by_group[axis]["_nbt_or_migration"][state] += 1
                if systems == {"windows"}:
                    by_group[axis]["_windows_specific"][state] += 1
            stream.write(json.dumps(row, sort_keys=True) + "\n")
    gates = {gate: gate_passes(totals, gate) for gate in ("native-full", "vanilla-full", "both-full")}
    return {"schema_version": 2, "reference": reference, "receipts": receipts,
            "replay_inputs": replay, "case_file_sha256": file_sha256(output),
            "totals": totals, "by_probe_and_group": by_group, "by_platform": by_platform,
            "probe_count": len(expected), "gates": gates, "server_parity_claim": False}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    add_reference_argument(parser)
    parser.add_argument("--upstream", type=Path, required=True)
    parser.add_argument("--report", type=Path, nargs="*", default=[])
    parser.add_argument("--cases-out", type=Path, required=True, help="JSON Lines case inventory")
    parser.add_argument("--summary-out", type=Path, required=True)
    parser.add_argument("--gate", choices=("observe", "native-full", "vanilla-full", "both-full"),
                        default="observe", help="Require complete evidence for the selected axes on both platforms")
    args = parser.parse_args()
    try:
        require(args.cases_out.resolve() != args.summary_out.resolve(), "output paths must differ")
        require(not any(p.resolve() in {args.cases_out.resolve(), args.summary_out.resolve()}
                        for p in args.report), "outputs cannot overwrite input reports")
        result = inventory(args.upstream, args.reference, args.report, args.cases_out)
        args.summary_out.parent.mkdir(parents=True, exist_ok=True)
        args.summary_out.write_text(json.dumps(result, indent=2, sort_keys=True) + "\n", encoding="utf-8")
        return 0 if args.gate == "observe" or result["gates"][args.gate] else 1
    except (OSError, ValueError, KeyError, TypeError, EOFError) as exc:
        print(f"coverage inventory error: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
