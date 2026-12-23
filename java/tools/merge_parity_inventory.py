#!/usr/bin/env python3
"""Combine Linux and Windows replay evidence against one sealed inventory."""
import argparse
from collections import Counter, defaultdict
import gzip
import json
from pathlib import Path
import re
import subprocess
import sys

sys.dont_write_bytecode = True
from parity_inventory import (
    CALX_TEXT, FEATURE_PROBE, FEATURE_SHARD, MAX_CASES_PER_SESSION, SESSION_BATCH_PROBE, STATUSES,
    feature_shard_cases, java_hello_profile,
    read_sealed_cases, reference_description, verify_text_profile,
)
from reference_profiles import VERSION, add_reference_argument, load_reference, require


SYSTEMS = {"linux", "windows"}
AXES = {"original_calcite": "native", "vanilla_goldens": "vanilla"}
NO_EVIDENCE = {"not_selected", "platform_excluded", "native_not_run"}
FAILURES = {"mismatch", "java_error", "reference_error", "native_error"}
FLAGS = ("explicit_stock_items_slice", "experimental_command_parse", "experimental_block_entity",
         "experimental_world_folder", "explicit_stock_features_slice")
LITERAL_TEXT = "explicit_literal_text_slice"
DIRECT_DENSITY = "explicit_direct_density_slice"
UNARY_DENSITY = "explicit_unary_density_slice"
ARITHMETIC_DENSITY = "explicit_arithmetic_density_slice"
ROUNDING_DENSITY = "explicit_rounding_density_slice"
POWER_DENSITY = "explicit_power_density_slice"
SELECTOR_DENSITY = "explicit_selector_density_slice"
SAVED_DATAFIX = "explicit_saved_datafix_slice"
FLAT_WORLDGEN_DATAFIX = "explicit_flat_worldgen_datafix_slice"
STRUCTURE_PALETTE_DATAFIX = "explicit_structure_palette_datafix_slice"
PROGRESS_DATAFIX = "explicit_progress_datafix_slice"
LEGACY_PROGRESS_DATAFIX = "explicit_legacy_progress_datafix_slice"
SCOREBOARD_DATAFIX = "explicit_scoreboard_datafix_slice"
LEGACY_WORLDGEN_DATAFIX = "explicit_legacy_worldgen_datafix_slice"
NOISE_WORLDGEN_DATAFIX = "explicit_noise_worldgen_datafix_slice"
MAP_DATAFIX = "explicit_map_datafix_slice"
POST_LAYOUT_FILEFIX = "explicit_post_layout_filefix_slice"
ADDITIONAL_FLAGS = ("explicit_extended_density_slice", "explicit_noise_density_slice", "explicit_blended_density_slice",
                    "explicit_split_level_filefix_slice", "explicit_legacy_level_filefix_slice",
                    "explicit_directory_packs_slice")
WORLD_FOLDER = "experimental_world_folder"
FILEFIX_FLAGS = {POST_LAYOUT_FILEFIX, "explicit_split_level_filefix_slice", "explicit_legacy_level_filefix_slice"}
ASSETS = {"registry_snapshot", "vanilla_bundle", "surface_assets", "carver_assets", "structure_assets", "feature_facts"}
SESSION_BATCH_SIZE = "cases_per_adapter_session"
TARGET_PERCENT = 99


def threshold_result(matches, total):
    """Use integer arithmetic so a rounded display percentage cannot pass the gate."""
    require(type(matches) is int and type(total) is int and 0 <= matches <= total and total > 0,
            "invalid threshold counts")
    required = (TARGET_PERCENT * total + 99) // 100
    return {"target_percent": TARGET_PERCENT, "matches": matches, "total": total,
            "required_matches": required, "additional_matches_needed": max(0, required - matches),
            "percent": 100 * matches / total, "met": matches >= required}


def digest(value):
    return isinstance(value, str) and re.fullmatch(r"[a-f0-9]{64}", value) is not None


def report_profile(report, reference):
    require(report["schema_version"] == 1 and report["reference"] == reference, "report reference differs")
    inputs = report["replay_inputs"]
    system = inputs["system"]
    require(inputs["version"] in (1, 2) and system in SYSTEMS and report["platform"].lower().startswith(system),
            "unsupported or inconsistent report platform")
    assets = inputs["java_assets_sha256"]
    require(digest(inputs["java_tree_sha256"]) and assets.keys() == ASSETS
            and all(value is None or digest(value) for value in assets.values()), "invalid Java fingerprint")
    flags = {name: report[name] for name in FLAGS}
    flags[LITERAL_TEXT] = report.get(LITERAL_TEXT, False)
    flags[CALX_TEXT] = report.get(CALX_TEXT, False)
    flags[DIRECT_DENSITY] = report.get(DIRECT_DENSITY, False)
    flags[UNARY_DENSITY] = report.get(UNARY_DENSITY, False)
    flags[ARITHMETIC_DENSITY] = report.get(ARITHMETIC_DENSITY, False)
    flags[ROUNDING_DENSITY] = report.get(ROUNDING_DENSITY, False)
    flags[POWER_DENSITY] = report.get(POWER_DENSITY, False)
    flags[SELECTOR_DENSITY] = report.get(SELECTOR_DENSITY, False)
    flags[SAVED_DATAFIX] = report.get(SAVED_DATAFIX, False)
    flags[FLAT_WORLDGEN_DATAFIX] = report.get(FLAT_WORLDGEN_DATAFIX, False)
    flags[STRUCTURE_PALETTE_DATAFIX] = report.get(STRUCTURE_PALETTE_DATAFIX, False)
    flags[PROGRESS_DATAFIX] = report.get(PROGRESS_DATAFIX, False)
    flags[LEGACY_PROGRESS_DATAFIX] = report.get(LEGACY_PROGRESS_DATAFIX, False)
    flags[SCOREBOARD_DATAFIX] = report.get(SCOREBOARD_DATAFIX, False)
    flags[LEGACY_WORLDGEN_DATAFIX] = report.get(LEGACY_WORLDGEN_DATAFIX, False)
    flags[NOISE_WORLDGEN_DATAFIX] = report.get(NOISE_WORLDGEN_DATAFIX, False)
    flags[MAP_DATAFIX] = report.get(MAP_DATAFIX, False)
    flags[POST_LAYOUT_FILEFIX] = report.get(POST_LAYOUT_FILEFIX, False)
    flags.update((name, report.get(name, False)) for name in ADDITIONAL_FLAGS)
    require(all(type(flag) is bool for flag in flags.values()), "invalid replay flags")
    verify_text_profile(report["java_adapter"], flags[CALX_TEXT], flags[LITERAL_TEXT],
                        assets["vanilla_bundle"] is not None)
    if system == "windows":
        advertised = report["java_adapter"]["probes"]
        if flags[WORLD_FOLDER]:
            require(advertised.get("world_folder") == 6, "Windows world_folder opt-in lacks a matching Hello")
        if any(flags[name] for name in FILEFIX_FLAGS):
            require(advertised.get("filefix") == 3, "Windows filefix opt-in lacks a matching Hello")
    return system, (inputs["java_tree_sha256"], assets, flags,
                    report["native_local_game_data"])


def java_runtime_profile(report):
    inputs = report["replay_inputs"]
    if inputs["version"] == 1:
        return None
    hello = java_hello_profile(report["java_adapter"])
    runtime = inputs["java_runtime"]
    hashes = {"launcher_sha256", "options_env_sha256"}
    require(isinstance(runtime, dict) and runtime.keys() in
            (hello.keys() | hashes, hello.keys() | hashes | {"perfdata_disabled"})
            and ("perfdata_disabled" not in runtime or runtime["perfdata_disabled"] is True)
            and all(digest(runtime[key]) for key in hashes)
            and all(runtime[key] == value for key, value in hello.items()), "invalid Java runtime fingerprint")
    return runtime


def case_results(report, axis, expected, scopes, system, feature_cases=None):
    rows = report["axes"][axis]
    selected = set(report["selected_probes"])
    selected_native = set(report["selected_native_probes"])
    require(selected_native <= selected <= expected.keys(), "invalid selected probes")
    require(rows["by_probe"].keys() == expected.keys() and rows["remaining_cases"].keys() <= expected.keys(),
            "report probe set differs")
    java = report["java_adapter"]
    require(java["adapter"] == "calcite-java" and java["game_version"] == VERSION, "invalid Java adapter")
    native = report["native_adapter"] or {}
    totals = Counter()
    for probe, sealed in expected.items():
        ids = sealed["hashes"].keys()
        version = sealed["probe_version"]
        omitted = {}
        counts = rows["by_probe"][probe]
        require(counts.keys() <= set(STATUSES) and all(type(n) is int and n > 0 for n in counts.values()),
                f"{probe}: invalid status counts")
        for status, cases in rows["remaining_cases"].get(probe, {}).items():
            require(status != "match" and status in STATUSES and len(cases) == counts.get(status),
                    f"{probe}: status is not backed by cases")
            for entry in cases:
                ident = entry if isinstance(entry, str) else entry["case_id"]
                require(ident in ids and ident not in omitted, f"{probe}: duplicate or unknown case {ident}")
                omitted[ident] = status
        require(sum(counts.values()) == len(ids) and len(ids) - len(omitted) == counts.get("match", 0),
                f"{probe}: invalid case accounting")
        totals.update(counts)
        for ident in ids:
            status = omitted.get(ident, "match")
            systems = scopes[probe, ident]
            chosen = probe in selected and (probe != FEATURE_PROBE or feature_cases is None or ident in feature_cases)
            require((status != "not_selected") == chosen, f"{probe}: invalid selection status for {ident}")
            if status == "platform_excluded":
                require(system not in systems, f"{probe}: in-platform case reported excluded")
            if status == "match":
                require(system in systems and java["probes"].get(probe) == version, f"{probe}: unsupported match")
                if axis == "original_calcite":
                    require(report["native_build_receipt_verified"] is True and digest(report["native_binary_sha256"])
                            and probe in selected_native and native.get("adapter") == "calcite"
                            and native.get("game_version") == VERSION and native["probes"].get(probe) == version,
                            f"{probe}: match needs a verified native adapter")
            if system in systems and status not in NO_EVIDENCE:
                yield (probe, ident), status
    require(rows["totals"] == totals, "incorrect report totals")


def merge(reports, reference, expected, scopes):
    profile = None
    seen = set()
    structures_session_sizes = set()
    native_profiles, java_runtimes, options_by_system = {}, {}, {}
    evidence = {axis: defaultdict(set) for axis in AXES}
    for report in reports:
        require(FEATURE_SHARD not in report, "reassemble feature case shards into their complete host inventory first")
        system, current = report_profile(report, reference)
        java_tree, assets, flags, native_data = current
        require(system not in options_by_system or options_by_system[system] == flags,
                "reports have different Java bytes, assets or options")
        options_by_system[system] = flags
        comparable = (java_tree, assets, {key: value for key, value in flags.items()
                                         if key != WORLD_FOLDER and key not in FILEFIX_FLAGS}, native_data)
        require(profile is None or profile == comparable, "reports have different Java bytes, assets or options")
        profile = comparable
        seen.add(system)
        selects_structures = SESSION_BATCH_PROBE in report["selected_probes"]
        batch_size = report.get(SESSION_BATCH_SIZE)
        require(SESSION_BATCH_SIZE not in report or (selects_structures and type(batch_size) is int
                and 1 <= batch_size <= MAX_CASES_PER_SESSION), "invalid structures session size")
        if selects_structures:
            structures_session_sizes.add(batch_size)
            require(len(structures_session_sizes) == 1, "reports have different structures session sizes")
        if report["native_adapter"] is not None:
            binary, receipt = report["native_binary_sha256"], report.get("native_receipt_sha256")
            require(digest(binary) and (receipt is None or digest(receipt)), "invalid native fingerprint")
            require(not report["native_build_receipt_verified"] or digest(receipt),
                    "verified native build lacks a receipt fingerprint")
            if system in native_profiles:
                require(report["native_build_receipt_verified"] is True and receipt is not None
                        and native_profiles[system] == (binary, receipt),
                        "same-platform native reports need identical verified binaries and receipts")
            native_profiles[system] = (binary, receipt) if report["native_build_receipt_verified"] is True else None
        runtime = java_runtime_profile(report)
        if system in java_runtimes:
            require(runtime is not None and runtime == java_runtimes[system],
                    "same-platform reports need identical recorded Java runtimes and option fingerprints")
        java_runtimes[system] = runtime
        for axis in AXES:
            for key, status in case_results(report, axis, expected, scopes, system):
                evidence[axis][key, system].add(status)

    if SYSTEMS <= options_by_system.keys():
        linux, windows = options_by_system["linux"], options_by_system["windows"]
        for group in ((WORLD_FOLDER,), FILEFIX_FLAGS):
            # Older Windows runs omitted these probes. An opted-in Windows
            # profile must match the Linux profile for the whole probe.
            if any(windows[key] for key in group):
                require(all(windows[key] == linux[key] for key in group),
                        "Windows and Linux storage replay options differ")

    results = {}
    for axis, cases in evidence.items():
        per_probe = defaultdict(Counter)
        per_system = {system: Counter() for system in sorted(SYSTEMS)}
        for key, systems in scopes.items():
            statuses = []
            for system in systems:
                claims = cases.get((key, system), set())
                status = "match" if claims == {"match"} else "failed" if claims & (FAILURES | {"match"}) else "unverified"
                statuses.append(status)
                per_system[system][status] += 1
            overall = "failed" if "failed" in statuses else "unverified" if "unverified" in statuses else "match"
            per_probe[key[0]][overall] += 1
        totals = sum(per_probe.values(), Counter())
        results[axis] = {"totals": totals, "by_platform": per_system, "by_probe": dict(per_probe),
                         "threshold_99": threshold_result(totals.get("match", 0), len(scopes)),
                         "full_match": totals.get("match", 0) == len(scopes)}
    java_tree, assets, _, native_data = profile
    flags = options_by_system.get("linux", options_by_system.get("windows"))
    inputs = {"java_tree_sha256": java_tree, "java_assets_sha256": assets,
              "options": flags, "options_by_system": options_by_system,
              "native_local_game_data": native_data, "java_runtime_by_system": java_runtimes,
              "native_verified_fingerprints_by_system": {
                  system: {"binary_sha256": pair[0], "receipt_sha256": pair[1]} if pair else None
                  for system, pair in native_profiles.items()}}
    batch_size = next(iter(structures_session_sizes), None)
    if batch_size is not None:
        inputs[SESSION_BATCH_SIZE] = batch_size
    return {"reference": reference, "systems_with_reports": sorted(seen), "replay_inputs": inputs,
            "axes": results, "server_parity_claim": False}


def join_feature_case_shards(reports, reference, expected, scopes):
    """Validate each sealed feature selection and reconstruct one complete probe report."""
    first = reports[0]
    common = None
    indexes = set()
    count = None
    axes = {axis: (Counter(), defaultdict(list)) for axis in AXES}
    differences = []
    for report in reports:
        shard = report[FEATURE_SHARD]
        chosen = feature_shard_cases(expected, shard)
        index = shard["index"]
        require(index not in indexes, "duplicate feature case shard")
        require(count is None or count == shard["count"], "feature case shard counts differ")
        count = shard["count"]
        indexes.add(index)
        require(report["selected_probes"] == report["selected_native_probes"] == [FEATURE_PROBE]
                and report["native_build_receipt_verified"] is True and digest(report.get("native_receipt_sha256"))
                and SESSION_BATCH_SIZE not in report and report.get("requested_gate") == "observe",
                "invalid feature case shard replay profile")
        stable = {key: value for key, value in report.items()
                  if key not in {FEATURE_SHARD, "axes", "verified_upstream_differences", "gates", "platform"}}
        require(common is None or common == stable, "feature case shards have different replay metadata")
        common = stable
        system, _ = report_profile(report, reference)
        for axis, (counts, remaining) in axes.items():
            # Exhaust the validator: its totals check runs after the last yielded case.
            for _ in case_results(report, axis, expected, scopes, system, chosen):
                pass
            rows = report["axes"][axis]
            row = rows["by_probe"][FEATURE_PROBE]
            excluded = sum(system not in scopes[FEATURE_PROBE, ident] for ident in chosen)
            require(row.get("platform_excluded", 0) == excluded, "feature case shard platform scope differs")
            counts.update({status: n for status, n in row.items() if status != "not_selected"})
            for status, cases in rows["remaining_cases"].get(FEATURE_PROBE, {}).items():
                if status != "not_selected":
                    remaining[status].extend(cases)
        differences.extend(report.get("verified_upstream_differences", []))
    require(indexes == set(range(count)), "missing feature case shard")
    reconstructed = {}
    for axis, (counts, remaining) in axes.items():
        base = first["axes"][axis]
        by_probe = {**base["by_probe"], FEATURE_PROBE: dict(counts)}
        remaining_cases = {key: value for key, value in base["remaining_cases"].items() if key != FEATURE_PROBE}
        if remaining:
            remaining_cases[FEATURE_PROBE] = dict(remaining)
        reconstructed[axis] = {"by_probe": by_probe, "remaining_cases": remaining_cases,
                               "totals": dict(sum(map(Counter, by_probe.values()), Counter())),
                               "full_match": False, "slice_match": False}
    return {**common, "platform": first["platform"], "axes": reconstructed, "gates": {"observe": True},
            "verified_upstream_differences": differences}


def single_platform_inventory(reports, reference, expected, scopes):
    """Rebuild one complete observed inventory from disjoint probe reports."""
    reports = list(reports)
    feature_reports = [report for report in reports if FEATURE_SHARD in report]
    if feature_reports:
        reports = [report for report in reports if FEATURE_SHARD not in report]
        reports.append(join_feature_case_shards(feature_reports, reference, expected, scopes))
    variable = {"axes", "selected_probes", "selected_native_probes", "verified_upstream_differences",
                "gates", "requested_gate", "platform", SESSION_BATCH_SIZE}
    common = None
    seen = set()
    axes = {axis: {"by_probe": {}, "remaining_cases": {}} for axis in AXES}
    differences = []
    for report in reports:
        selected = set(report["selected_probes"])
        require(selected and not selected & seen, "inventory shards must select disjoint probes")
        require(set(report["selected_native_probes"]) == selected and report["native_build_receipt_verified"] is True
                and digest(report.get("native_receipt_sha256")), "inventory shard needs a verified native receipt")
        stable = {key: value for key, value in report.items() if key not in variable}
        require(common is None or stable == common, "inventory shards have different replay metadata")
        common = stable
        system = report["replay_inputs"]["system"]
        for axis, result in axes.items():
            for probe in selected:
                counts = report["axes"][axis]["by_probe"][probe]
                expected_exclusions = sum(system not in scopes[probe, case] for case in expected[probe]["hashes"])
                require(counts.get("platform_excluded", 0) == expected_exclusions, "inventory platform scope differs")
                result["by_probe"][probe] = counts
                if probe in report["axes"][axis]["remaining_cases"]:
                    result["remaining_cases"][probe] = report["axes"][axis]["remaining_cases"][probe]
        differences.extend(report.get("verified_upstream_differences", []))
        seen.update(selected)
    require(seen == expected.keys() and common is not None, "inventory shards omit sealed probes")
    verified = merge(reports, reference, expected, scopes)
    if SESSION_BATCH_SIZE in verified["replay_inputs"]:
        common[SESSION_BATCH_SIZE] = verified["replay_inputs"][SESSION_BATCH_SIZE]
    for axis, result in axes.items():
        totals = Counter()
        for counts in result["by_probe"].values():
            totals.update(counts)
        require(totals.get("not_selected", 0) == 0 and sum(totals.values()) == len(scopes)
                and totals.get("match", 0) == verified["axes"][axis]["by_platform"][system].get("match", 0),
                "inventory shard accounting differs")
        result.update(totals=dict(totals), full_match=False, slice_match=False)
    return {**common, "platform": reports[0]["platform"], "axes": axes,
            "selected_probes": sorted(seen), "selected_native_probes": sorted(seen),
            "verified_upstream_differences": differences, "requested_gate": "observe", "gates": {"observe": True},
            "server_parity_claim": False}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    add_reference_argument(parser)
    parser.add_argument("--upstream", type=Path, required=True)
    parser.add_argument("--gate", choices=("observe", "native-full", "vanilla-full", "native-99", "vanilla-99"), default="observe")
    parser.add_argument("--single-platform-inventory", action="store_true",
                        help="Join complete disjoint probe shards and preserve observed case counts")
    parser.add_argument("reports", type=Path, nargs="+")
    args = parser.parse_args()
    try:
        manifest, expected, quarantine, sha = load_reference(args.upstream, args.reference)
        reference = reference_description(manifest, expected, quarantine, sha)
        scopes = {}
        for probe, sealed in expected.items():
            cases = read_sealed_cases(args.upstream, probe, manifest["fixture_files"])
            for ident in sealed["hashes"]:
                system = cases[ident][1].get("system")
                require(system is None or system in SYSTEMS, "unsupported case platform")
                scopes[probe, ident] = SYSTEMS if system is None else {system}

        def reports():
            for path in args.reports:
                opentext = gzip.open if path.suffix == ".gz" else open
                with opentext(path, "rt", encoding="utf-8") as src:
                    yield json.load(src)

        require(not args.single_platform_inventory or args.gate == "observe",
                "a single-platform inventory is observational; use the cross-platform merge for gates")
        reducer = single_platform_inventory if args.single_platform_inventory else merge
        result = reducer(reports(), reference, expected, scopes)
        print(json.dumps(result, indent=2, sort_keys=True))
        if args.gate == "observe":
            return 0
        if args.gate.endswith("-99"):
            inputs = result["replay_inputs"]
            require(set(result["systems_with_reports"]) == SYSTEMS
                    and all(inputs["java_runtime_by_system"].get(s) for s in SYSTEMS),
                    "99% gate requires recorded Java runtimes from Linux and Windows")
            if args.gate == "native-99":
                require(all(inputs["native_verified_fingerprints_by_system"].get(s) for s in SYSTEMS),
                        "native 99% gate requires verified native receipts on both platforms")
            axis = next(axis for axis, gate in AXES.items() if args.gate == f"{gate}-99")
            return 0 if result["axes"][axis]["threshold_99"]["met"] else 1
        return 0 if any(args.gate == f"{gate}-full" and result["axes"][axis]["full_match"]
                        for axis, gate in AXES.items()) else 1
    except (OSError, TypeError, ValueError, EOFError, KeyError, AttributeError, subprocess.SubprocessError) as exc:
        print(f"parity merge error: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
