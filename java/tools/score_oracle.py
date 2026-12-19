#!/usr/bin/env python3
"""Score this Java adapter against the original published SHA-256 Oracle goldens."""
import argparse
import base64
import collections
import hashlib
import json
import math
import os
import platform
import struct
import subprocess
import sys
from pathlib import Path

from oracle_unordered import normalize_vanilla_blobs
from reference_profiles import (
    DEFAULT_REFERENCE, VERSION, add_reference_argument, load_manifest, load_reference,
    require, sealed_case_files, validate_checkout,
)

UPSTREAM_SHA = "2246d8100a78d9ab7784a3907e5d95fb0e051c80"
BITS64 = (1 << 64) - 1
MAX_RESPONSE = 128 << 20


def splitmix64(seed):
    while True:
        seed = (seed + 0x9e3779b97f4a7c15) & BITS64
        z = seed
        z = ((z ^ (z >> 30)) * 0xbf58476d1ce4e5b9) & BITS64
        z = ((z ^ (z >> 27)) * 0x94d049bb133111eb) & BITS64
        yield z ^ (z >> 31)


def floating(value):
    if isinstance(value, str) and "0x" in value.lower():
        return float.fromhex(value)
    return float(value)


def blob(spec):
    if isinstance(spec, str):
        return base64.b64decode(spec, validate=True)
    if isinstance(spec, list):
        return b"".join(map(blob, spec))
    if not isinstance(spec, dict):
        raise ValueError("invalid blob definition")
    if "gen" in spec:
        kind = spec["gen"]
        rng = splitmix64(int(spec["seed"]))
        count = int(spec["count"])
        if count < 0 or count > 2_000_000:
            raise ValueError(f"invalid count: {count}")
        if kind == "f64_bits":
            return b"".join(struct.pack(">Q", next(rng)) for _ in range(count))
        if kind == "f32_bits":
            return b"".join(struct.pack(">I", next(rng) >> 32) for _ in range(count))
        raw = spec.get("ranges")
        if raw is None:
            raw = [(spec["min"], spec["max"])]
        if kind == "i32_range":
            ranges = [(int(a), int(b)) for a, b in raw]
            return b"".join(struct.pack(">i", a + next(rng) % (b-a+1))
                            for _ in range(count) for a, b in ranges)
        if kind in ("f64_range", "f32_range"):
            ranges = [(floating(a), floating(b)) for a, b in raw]
            return b"".join(pack_float(kind[:3], a + (b-a) * ((next(rng) >> 11) * (2.0 ** -53)))
                            for _ in range(count) for a, b in ranges)
        raise ValueError(f"unknown generator: {kind}")
    if len(spec) != 1:
        raise ValueError("blob specification needs exactly one encoding")
    key, values = next(iter(spec.items()))
    if key == "hex":
        return b"".join(bytes.fromhex(x) for x in values)
    if key in ("f64", "f32"):
        return b"".join(pack_float(key, floating(x)) for x in values)
    if key in ("f64_bits", "f32_bits"):
        fmt = ">Q" if key == "f64_bits" else ">I"
        return b"".join(struct.pack(fmt, int(x, 16)) for x in values)
    if key in ("i32", "i64"):
        fmt = ">i" if key == "i32" else ">q"
        return b"".join(struct.pack(fmt, int(x)) for x in values)
    raise ValueError(f"unknown literal blob encoding: {key}")


def pack_float(kind, value):
    fmt = ">d" if kind == "f64" else ">f"
    try:
        return struct.pack(fmt, value)
    except OverflowError:
        return struct.pack(fmt, math.copysign(math.inf, value))


def exact(stream, count):
    data = stream.read(count)
    if len(data) != count:
        raise EOFError(f"adapter ended after {len(data)} of {count} bytes")
    return data


def exchange(proc, request, blobs=()):
    header = json.dumps(dict(request, blobs=[len(b) for b in blobs]),
                        ensure_ascii=False, separators=(",", ":"), allow_nan=False).encode()
    proc.stdin.write(struct.pack(">I", len(header)))
    proc.stdin.write(header)
    for data in blobs:
        proc.stdin.write(data)
    proc.stdin.flush()
    size, = struct.unpack(">I", exact(proc.stdout, 4))
    if size < 1 or size > 64 << 20:
        raise ValueError(f"invalid adapter header length {size}")
    reply = json.loads(exact(proc.stdout, size))
    lengths = reply.get("blobs", [])
    if not isinstance(lengths, list) or any(type(n) is not int or n < 0 for n in lengths):
        raise ValueError("invalid adapter response blob lengths")
    if sum(lengths) > MAX_RESPONSE:
        raise ValueError("adapter response exceeds limit")
    return reply, [exact(proc.stdout, n) for n in lengths]


def digest(output, blobs):
    canonical = json.dumps(output, ensure_ascii=False, sort_keys=True, separators=(",", ":"),
                           allow_nan=False).encode("utf-8")
    d = hashlib.sha256(canonical)
    for data in blobs:
        d.update(struct.pack(">Q", len(data)))
        d.update(data)
    return d.hexdigest()


def parse_cases(probe, documents):
    result = {}
    for casefile, doc in documents:
        if doc["probe"] != probe:
            raise ValueError(f"wrong probe in {casefile}")
        for case in doc["cases"]:
            ident = case["id"]
            if ident in result:
                raise ValueError(f"duplicate case: {probe}/{ident}")
            result[ident] = (doc["probe_version"], case)
    return result


def read_cases(path, probe):
    paths = sorted((path / "cases" / probe).glob("*.json"))
    return parse_cases(probe, ((p, json.loads(p.read_text(encoding="utf-8"))) for p in paths))


def score(args):
    upstream = args.upstream.resolve()
    expected_dir = upstream / "expected" / VERSION
    if args.intrinsics:
        require(args.reference == DEFAULT_REFERENCE, "the selected reference profile is strict-math only")
        manifest, manifest_hash = load_manifest()
        commit = validate_checkout(upstream, manifest)
        expected = {}
        expected_dir = expected_dir / "intrinsics"
        for path in sorted(expected_dir.glob("*.json")):
            doc = json.loads(path.read_text(encoding="utf-8"))
            if "hashes" in doc:
                expected[path.stem] = doc
    else:
        manifest, expected, _, manifest_hash = load_reference(upstream, args.reference)
        commit = manifest["source_commit"]
    if not expected:
        raise ValueError(f"no expected hashes found in {expected_dir}")
    selected = set(args.probe or expected)
    if not selected <= set(expected):
        raise ValueError(f"unknown selected probes: {', '.join(sorted(selected - set(expected)))}")
    n_reference = sum(len(doc["hashes"]) for doc in expected.values())
    command = [args.java, "-cp", str(args.classes.resolve()), "calcite.oracle.Main"]
    if args.intrinsics:
        command.append("--intrinsics")
    proc = subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    rows = {}
    failures = []
    request_id = 0
    try:
        hello, blobs = exchange(proc, {"type": "hello", "protocol": 1})
        if hello.get("type") != "hello" or hello.get("protocol") != 1 or blobs:
            raise ValueError("invalid rig hello")
        if hello.get("game_version") != VERSION:
            raise ValueError(f"adapter targets the wrong game version: {hello.get('game_version')}")
        supported = hello["probes"]
        for probe in sorted(selected):
            baseline = expected[probe]
            row = collections.Counter()
            rows[probe] = row
            if supported.get(probe) != baseline["probe_version"]:
                # The pinned denominator is a recorded snapshot. Do not count an absent probe as green.
                row["unimplemented"] += len(baseline["hashes"])
                continue
            cases = (read_cases(upstream, probe) if args.intrinsics else
                     parse_cases(probe, sealed_case_files(upstream, probe, manifest["fixture_files"])))
            for ident, sha in baseline["hashes"].items():
                record = cases.get(ident)
                if not record or record[0] != baseline["probe_version"]:
                    row["error"] += 1
                    failures.append((probe, ident, "case missing or wrong version"))
                    continue
                _, case = record
                if case.get("system", platform.system().lower()) != platform.system().lower():
                    row["elsewhere"] += 1
                    continue
                request_id += 1
                request = {"type": "run", "id": request_id, "probe": probe, "case": ident, "input": case["input"]}
                reply, data = exchange(proc, request, [blob(b) for b in case.get("blobs", [])])
                if reply.get("type") != "result" or reply.get("id") != request_id:
                    raise ValueError(f"misrouted response for request {request_id}")
                status = reply.get("status")
                if status == "ok":
                    try:
                        normalized = normalize_vanilla_blobs(probe, case.get("unordered"), data)
                        got = digest(reply["output"], normalized)
                    except ValueError as ex:
                        status = "error"
                        failures.append((probe, ident, f"reference normalization: {ex}"))
                    else:
                        status = "pass" if got == sha else "fail"
                        if status == "fail":
                            failures.append((probe, ident, f"expected {sha}, got {got}"))
                elif status in ("unimplemented", "error"):
                    failures.append((probe, ident, str(reply.get("message", status))))
                else:
                    raise ValueError(f"invalid adapter result status {status!r}")
                row[status] += 1
        bye, blobs = exchange(proc, {"type": "bye"})
        if bye.get("type") != "bye" or blobs:
            raise ValueError("invalid rig bye")
        proc.stdin.close()
        if proc.wait(timeout=10) != 0:
            raise ValueError(f"adapter exited {proc.returncode}")
    finally:
        if proc.poll() is None:
            proc.kill()
            proc.wait()
    counts = sum(rows.values(), collections.Counter())
    print(f"Reference {VERSION} ({'intrinsics' if args.intrinsics else 'strict-math'}), commit {commit}")
    print(f"Published reference hashes: {n_reference}; compared probes: {', '.join(sorted(selected & supported.keys()))}")
    for probe, row in rows.items():
        if row["unimplemented"] == sum(row.values()) and not args.show_unimplemented:
            continue
        print(f"{probe:17} " + " ".join(f"{key}={value}" for key, value in sorted(row.items())))
    for probe, ident, message in failures[:args.show_failures]:
        print(f"  {probe}/{ident}: {message}")
    print("Totals: " + " ".join(f"{key}={value}" for key, value in sorted(counts.items())))
    adapted_failures = sum(row["unimplemented"] for probe, row in rows.items() if probe in supported)
    if args.report:
        report = {"reference_commit": commit, "reference_version": VERSION, "reference_hashes": n_reference,
                  "adapter": hello["adapter"], "adapter_probes": supported,
                  "totals": counts, "probes": rows, "case_errors": failures}
        if args.reference != DEFAULT_REFERENCE:
            report["reference_manifest_sha256"] = manifest_hash
        args.report.write_text(json.dumps(report, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    if args.implemented_only:
        # CI slice gate; this is never a claim of complete parity.
        return 0 if counts["pass"] and not (counts["error"] or counts["fail"] or adapted_failures) else 1
    # An explicitly selected probe may be checked on just this platform; the unfiltered full
    # invocation must never present a platform-excluded case as a completed comparison.
    excluded_from_full = counts["elsewhere"] if not args.probe else 0
    return 0 if counts["pass"] and not (counts["error"] or counts["fail"] or counts["unimplemented"]
                                        or excluded_from_full) else 1


def main():
    p = argparse.ArgumentParser(description=__doc__)
    add_reference_argument(p)
    p.add_argument("--upstream", required=True, type=Path)
    p.add_argument("--classes", type=Path, default=Path("target/jdk-build/classes"))
    home = os.environ.get("JAVA_HOME")
    p.add_argument("--java", default=str(Path(home) / "bin" / "java") if home else "java")
    p.add_argument("--probe", action="append")
    p.add_argument("--intrinsics", action="store_true")
    p.add_argument("--implemented-only", action="store_true", help="CI slice gate; ignores entirely missing probes, not cases of advertised probes")
    p.add_argument("--show-unimplemented", action="store_true")
    p.add_argument("--show-failures", type=int, default=20)
    p.add_argument("--report", type=Path)
    args = p.parse_args()
    try:
        return score(args)
    except (OSError, ValueError, EOFError, KeyError, subprocess.SubprocessError) as ex:
        print(f"oracle error: {ex}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
