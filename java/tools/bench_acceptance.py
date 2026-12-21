#!/usr/bin/env python3
"""Time each requested Calcite/Vanilla probe only after exact matched-output checks."""
import argparse
from collections import defaultdict
import hashlib
import json
import os
from pathlib import Path
import platform
import resource
import signal
import statistics
import subprocess
import time

import bench_oracle as bench
from prepare_vanilla_benchmark import BUNDLE_SHA256, PIN
from reference_profiles import VERSION, load_reference

PROBES = ("chunk", "rng", "light", "chunk_nbt", "ticks", "palette")
OPTIONAL_PROBES = ("biomes", "terrain", "density")
DENSITY_FLAGS = tuple("--density-" + name + "-slice" for name in
    ("direct", "unary", "arithmetic", "rounding", "power", "selector", "noise", "blended", "extended"))


def cp_digest(roots):
    d = hashlib.sha256()
    for index, root in enumerate(roots):
        bench.checked(root.is_dir(), f"classes directory missing: {root}")
        for file in sorted(x for x in root.rglob("*") if x.is_file()):
            name = file.relative_to(root).as_posix().encode()
            d.update(f"{index}:{len(name)}:".encode() + name)
            with file.open("rb") as resource_file:
                d.update(hashlib.file_digest(resource_file, "sha256").digest())
    return d.hexdigest()


def timed_process(argv, cwd, records, versions, args, name):
    def timeout(_signum, _frame):
        raise TimeoutError(f"{name} exceeded adapter process timeout")

    def verify(proc):
        sizes = []
        for rid, probe, ident, golden, request, _ in records:
            out, data = bench.run_frame(proc, request, rid)
            sha = bench.digest(out, data)
            bench.checked(sha == golden, f"{name} {probe}/{ident}: expected {golden}, got {sha}")
            sizes.append(sum(map(len, data)))
        return sizes

    def sweep(proc, sizes):
        for (rid, probe, ident, _, request, _), size in zip(records, sizes):
            _, data = bench.run_frame(proc, request, rid)
            bench.checked(sum(map(len, data)) == size, f"{name}: output length changed: {probe}/{ident}")

    old_handler = signal.signal(signal.SIGALRM, timeout)
    signal.alarm(args.timeout)
    before = resource.getrusage(resource.RUSAGE_CHILDREN)
    try:
        with bench.adapter(argv, cwd) as (proc, hello, start):
            bench.checked(hello.get("protocol") == 1 and all(hello["probes"].get(p) == v for p,v in versions.items()),
                          f"{name} announces incompatible probe versions")
            if name == "vanilla":
                bench.checked(hello.get("adapter") == "vanilla", "expected live Vanilla adapter")
            sizes = verify(proc)
            timings = []
            if not args.verify_only:
                for _ in range(args.warmup):
                    sweep(proc, sizes)
                for _ in range(args.rounds):
                    t0 = time.perf_counter_ns()
                    sweep(proc, sizes)
                    timings.append((time.perf_counter_ns() - t0)/1e6)
                bench.checked(verify(proc) == sizes, "post-timing exact check differed")
            sample = {"startup_ms": start/1e6, "round_ms": timings, "peak_rss_kib": bench.linux_peak_kib(proc.pid),
                      "about": hello.get("about", {}), "verified_payload_bytes": sum(sizes)}
    finally:
        signal.alarm(0)
        signal.signal(signal.SIGALRM, old_handler)
    after = resource.getrusage(resource.RUSAGE_CHILDREN)
    sample["total_child_cpu_seconds_including_check_and_warmup"] = (
        after.ru_utime - before.ru_utime + after.ru_stime - before.ru_stime)
    return sample


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--upstream", type=Path, required=True)
    p.add_argument("--classes", type=Path, action="append", required=True, help="Class directories in classpath order")
    p.add_argument("--java", type=Path, required=True)
    p.add_argument("--java-build-commit", required=True, help="Build provenance supplied by the operator")
    p.add_argument("--native", type=Path, required=True)
    p.add_argument("--native-receipt", type=Path, required=True)
    p.add_argument("--vanilla-config", type=Path, help="Pinned config emitted by prepare_vanilla_benchmark.py")
    p.add_argument("--bundle", type=Path, help="Pinned Mojang bundle for Java stock density router assets")
    p.add_argument("--probe", choices=PROBES + OPTIONAL_PROBES, action="append")
    p.add_argument("--case", action="append", metavar="PROBE/ID", help="Optional explicit case filter; not full-family timing")
    p.add_argument("--cpu", required=True, type=int)
    p.add_argument("--warmup", type=int, default=6)
    p.add_argument("--rounds", type=int, default=12)
    p.add_argument("--forks", type=int, default=4)
    p.add_argument("--timeout", type=int, default=360, help="Wall-time limit per adapter process")
    p.add_argument("--heap", default="512m", help="Same starting/max heap for both JVM adapters")
    p.add_argument("--verify-only", action="store_true")
    p.add_argument("--report", type=Path, required=True)
    a = p.parse_args()
    bench.checked(platform.system() == "Linux", "affinity, timing and RSS are defined for Linux")
    bench.checked(min(a.forks, a.warmup, a.rounds, a.timeout) > 0, "timing counts and timeout must be positive")
    bench.checked(a.cpu in os.sched_getaffinity(0), f"CPU {a.cpu} not available")
    os.sched_setaffinity(0, {a.cpu})
    upstream = a.upstream.resolve()
    native = a.native.resolve()
    manifest, _, _, identity = load_reference(upstream, PIN)
    receipt = json.loads(a.native_receipt.read_text())
    with native.open("rb") as f:
        executable_sha = hashlib.file_digest(f, "sha256").hexdigest()
    bench.checked(receipt["source_commit"] == manifest["source_commit"]
                  and receipt["calx_commit"] == manifest["calx_commit"] and receipt["release"] is True
                  and receipt["target"] == "src/rig/adapter.calx" and receipt["binary_sha256"] == executable_sha,
                  "native receipt does not match the release adapter and source pin")
    roots = [q.resolve() for q in a.classes]
    common = ["-XX:-UsePerfData", f"-Xms{a.heap}", f"-Xmx{a.heap}"]
    java = [str(a.java.resolve()), *common, "-cp", os.pathsep.join(map(str, roots)), "calcite.oracle.Main"]
    if "density" in (a.probe or ()):
        java.extend(DENSITY_FLAGS)
    if a.bundle:
        with a.bundle.open("rb") as file:
            bench.checked(hashlib.file_digest(file, "sha256").hexdigest() == BUNDLE_SHA256,
                          "the supplied bundle differs from the pinned Mojang server")
        java.extend(("--vanilla-bundle", str(a.bundle.resolve())))
    adapters = {"java": (java, upstream), "calx": ([str(native)], upstream)}
    provenance = {"java_build_commit_operator_supplied": a.java_build_commit, "java_classpath_sha256": cp_digest(roots),
                  "java_version": subprocess.check_output([java[0], "-version"], stderr=subprocess.STDOUT,
                                                         text=True).strip(),
                  "calx_receipt": receipt}
    if a.bundle:
        provenance["java_bundle_sha256"] = BUNDLE_SHA256
    if a.vanilla_config:
        doc = json.loads(a.vanilla_config.read_text())
        bench.checked(doc["game_version"] == VERSION and doc["adapter"] == "vanilla"
                      and doc["source_commit"] == manifest["source_commit"]
                      and doc["bundle_sha256"] == BUNDLE_SHA256 and "strict-math" in doc["configs"],
                      "wrong Vanilla executable provenance")
        cmd = [doc["argv"][0], *common, *doc["configs"]["strict-math"], *doc["argv"][1:]]
        adapters["vanilla"] = (cmd, Path(doc["cwd"]))
        provenance["vanilla_profile"] = {"bundle_sha256": doc["bundle_sha256"], "javac": doc["javac"],
                                         "math": "strict-math",
                                         "java_version": subprocess.check_output([cmd[0], "-version"],
                                                                                stderr=subprocess.STDOUT,
                                                                                text=True).strip()}
    report = {"qualification": "process-pipe oracle; not server TPS, multiplayer or isolated kernel throughput",
              "game_version": VERSION, "reference": PIN, "manifest_sha256": identity,
              "reference_commit": manifest["source_commit"], "provenance": provenance,
              "platform": platform.platform(), "affinity": sorted(os.sched_getaffinity(0)),
              "cpu_model": next((s.partition(":")[2].strip() for s in Path("/proc/cpuinfo").read_text().splitlines()
                                 if s.startswith("model name")), None),
              "params": {"warmup": a.warmup, "rounds": a.rounds, "forks": a.forks, "heap": a.heap,
                         "timeout_s": a.timeout, "verify_only": a.verify_only}, "families": {}}

    def write():
        a.report.parent.mkdir(parents=True, exist_ok=True)
        temp = a.report.with_suffix(a.report.suffix + ".tmp")
        temp.write_text(json.dumps(report, indent=2) + "\n")
        temp.replace(a.report)

    failures = False
    families = list(dict.fromkeys(a.probe or PROBES))
    requested = set(a.case or [])
    bench.checked(all(c.split("/",1)[0] in families and "/" in c for c in requested),
                  "each --case must identify a selected PROBE/ID")
    for probe in families:
        versions, all_records = bench.workload(upstream, [probe])
        if requested:
            records = tuple(r for r in all_records if f"{probe}/{r[2]}" in requested)
            want = {s for s in requested if s.startswith(probe + "/")}
            bench.checked(want == {f"{probe}/{r[2]}" for r in records}, f"unknown or platform-ineligible case in {want}")
            if not records:
                continue
        else:
            records = all_records
        result = {"cases": [x[2] for x in records], "eligible_cases": len(all_records),
                  "request_sha256": hashlib.sha256(b"".join(r[4] for r in records)).hexdigest(),
                  "exact_goldens": {r[2]: r[3] for r in records}, "measurements": {}, "errors": {}}
        report["families"][probe] = result
        runs = defaultdict(list)
        labels = list(adapters)
        # Rotate each position to reduce warm-up/thermal order effects (reverse every full cycle).
        for fork in range(1 if a.verify_only else a.forks):
            rotated = labels[fork % len(labels):] + labels[:fork % len(labels)]
            if fork // len(labels) % 2:
                rotated.reverse()
            for name in rotated:
                if name in result["errors"]:
                    continue
                cmd, cwd = adapters[name]
                try:
                    runs[name].append(timed_process(cmd, cwd, records, versions, a, name))
                    print(f"{probe} {name} fork {fork+1}: {len(records)} exact cases", flush=True)
                except (ValueError, EOFError, TimeoutError, OSError) as e:
                    failures = True
                    result["errors"][name] = str(e)
                    print(f"{probe} {name}: NOT COMPARABLE: {e}", flush=True)
                write()
        for name, rows in runs.items():
            if name in result["errors"]:
                continue
            rss = [row["peak_rss_kib"] for row in rows if row["peak_rss_kib"] is not None]
            m = {"processes": rows, "startup_ms": bench.median_p95([r["startup_ms"] for r in rows]),
                 "rss_kib_median": statistics.median(rss) if rss else None}
            if not a.verify_only:
                m["sweep_ms"] = bench.median_p95([x for row in rows for x in row["round_ms"]])
                m["cases_per_second"] = 1000 * len(records)/m["sweep_ms"]["median"]
            result["measurements"][name] = m
        if not a.verify_only and "java" in result["measurements"]:
            result["java_throughput_ratios"] = {
                name: result["measurements"]["java"]["cases_per_second"] / m["cases_per_second"]
                for name, m in result["measurements"].items() if name != "java"}
        write()
    return int(failures)


if __name__ == "__main__":
    raise SystemExit(main())
