#!/usr/bin/env python3
"""Three-way production light-engine comparison using upstream light_timing workloads.

This is an isolated component fixture over persistent rig pipes, not a server tick benchmark.
"""
import argparse
from contextlib import contextmanager
import hashlib
import json
import os
from pathlib import Path
import signal
import statistics
import time

import bench_oracle as bench
from prepare_vanilla_benchmark import BUNDLE_SHA256, PIN
from reference_profiles import VERSION, load_manifest, validate_checkout
from score_oracle import splitmix64

# Copy of the weighted stock state pool in pinned cases/light/gen.calx.
POOL = ([0, 0, 0, 18650, 661, 30518, 8597, 2362, 294, 89, 8666, 5544] * 3
        + [1, 1, 10, 88, 15182, 11214] * 3
        + [4926, 8676, 8555, 16615, 24197, 8686, 14739, 8693, 24333, 16826, 11722, 11213, 105, 30521]
        + [15178, 15180, 15179, 5474, 5524, 19170, 8589, 16796, 6875, 13062, 24144] * 2)
SCENARIOS = {
    "smoke": (1, 500, 100, 3),     # Smaller 3x3 derivative; not the upstream recorded workload.
    "flat": (4, 0, 0, 1),
    "terrain": (3, 40_000, 0, 2),
    "edits": (3, 40_000, 5_000, 3),
}


def fixture(scenario):
    radius, blocks, edits, seed = SCENARIOS[scenario]
    coords = [(x,z) for x in range(-radius,radius+1) for z in range(-radius,radius+1)]
    ops = [["chunk", x, z] for x,z in coords]
    for cx,cz in coords:
        x,z = cx * 16,cz * 16
        for y,state in enumerate([88,10,10,9], -64):
            ops.append(["fill",x,y,z,x+15,y,z+15,state])
    lo, hi = -radius*16, radius*16+15
    ops.append(["fill",lo,-60,lo,hi,-20,hi,1])
    gen = splitmix64(seed)

    def random_op(notify, count):
        value = next(gen)
        value -= (1 << 64) if value >> 63 else 0
        return ["random",notify,str(value),count,POOL,lo,-60,lo,hi,40,hi]

    ops.append(random_op(0, blocks))
    for x,z in coords:
        ops.extend([["sources",x,z],["sections",x,z],["run"],["enable",x,z,0],["retain",x,z,0]])
    for x,z in coords:
        ops.extend([["propagate",x,z],["run"]])
    if edits:
        ops.extend([random_op(1, edits), ["run"]])
    ops.append(["light",0,0])
    plain = [op if op[0] != "random" else ["random",0,*op[2:]]
             for op in ops if op[0] in {"chunk","fill","random"}]
    return [(i, bench.pack({"id": f"{scenario}-{name}",
                           "input": {"min_y": -64, "sections": 24, "sky": 1, "ops": selected}},
                          "light", i)[0])
            for i, name, selected in [(1,"whole",ops),(2,"plain",plain)]]


@contextmanager
def deadline(seconds):
    def timeout(_sig, _frame): raise TimeoutError("adapter process timed out")
    old = signal.signal(signal.SIGALRM, timeout)
    signal.alarm(seconds)
    try:
        yield
    finally:
        signal.alarm(0)
        signal.signal(signal.SIGALRM, old)


def measure(argv, cwd, frames, args, label, witness):
    with deadline(args.timeout), bench.adapter(argv, cwd) as (p, hello, startup):
        bench.checked(hello.get("protocol") == 1 and hello["probes"].get("light") == 1
                      and (label != "vanilla" or hello.get("adapter") == "vanilla"), "not the live v1 light adapter")

        def verify():
            return [bench.digest(*bench.run_frame(p, frame, rid)) for rid, frame in frames]

        hashes = verify()
        if witness:
            bench.checked(hashes == witness, f"{label} differs from native Calcite whole/plain output: {hashes} vs {witness}")
        t = [[], []]
        if not args.verify_only:
            for k in range(args.warmup + args.rounds):
                # Alternate which half is first; both do the same block edits.
                for i in ([0,1] if k % 2 == 0 else [1,0]):
                    rid, frame = frames[i]
                    start = time.perf_counter_ns()
                    bench.run_frame(p, frame, rid)
                    elapsed = (time.perf_counter_ns() - start) / 1e6
                    if k >= args.warmup:
                        t[i].append(elapsed)
            bench.checked(verify() == hashes, "post-run output changed")
        return {"rounds_whole_ms": t[0], "rounds_plain_ms": t[1],
                "peak_rss_kib": bench.linux_peak_kib(p.pid), "startup_ms": startup/1e6}, hashes


def main():
    p = argparse.ArgumentParser(description=__doc__)
    for f in ("upstream","java","native","native-receipt","vanilla-config","report"):
        p.add_argument(f"--{f}", type=Path, required=True)
    p.add_argument("--classes", type=Path, action="append", required=True)
    p.add_argument("--cpu", type=int, required=True)
    p.add_argument("--scenario", choices=SCENARIOS, default="smoke")
    p.add_argument("--forks", type=int, default=4)
    p.add_argument("--warmup", type=int, default=4)
    p.add_argument("--rounds", type=int, default=8)
    p.add_argument("--timeout", type=int, default=180)
    p.add_argument("--verify-only", action="store_true")
    a = p.parse_args()
    bench.checked(min(a.forks,a.warmup,a.rounds,a.timeout)>0, "positive count required")
    os.sched_setaffinity(0, {a.cpu})
    cwd = a.upstream.resolve()
    manifest, _ = load_manifest(PIN)
    source = validate_checkout(cwd, manifest)
    with a.native.open("rb") as fd:
        native_sha = hashlib.file_digest(fd,"sha256").hexdigest()
    receipt = json.loads(a.native_receipt.read_text())
    bench.checked(receipt.get("binary_sha256") == native_sha and receipt.get("source_commit") == source
                  and receipt.get("calx_commit") == manifest["calx_commit"] and receipt.get("release") is True,
                  "native receipt mismatch")
    vanilla = json.loads(a.vanilla_config.read_text())
    bench.checked(vanilla.get("game_version") == VERSION and vanilla.get("source_commit") == source
                  and vanilla.get("bundle_sha256") == BUNDLE_SHA256, "Vanilla executable receipt mismatch")
    jvm = ["-XX:-UsePerfData","-Xms512m","-Xmx512m"]
    commands = {
        "calx": ([str(a.native.resolve())], cwd),
        "java": ([str(a.java.resolve()), *jvm, "-cp", os.pathsep.join(str(q.resolve()) for q in a.classes),
                  "calcite.oracle.Main"], cwd),
        "vanilla": ([vanilla["argv"][0], *jvm, *vanilla["configs"]["strict-math"], *vanilla["argv"][1:]], Path(vanilla["cwd"])),
    }
    frames = fixture(a.scenario)
    matches = None
    rows = {k: [] for k in commands}
    for fork in range(1 if a.verify_only else a.forks):
        labels = list(commands)
        at = fork % len(labels)
        for k in labels[at:] + labels[:at]:
            row,h = measure(*commands[k], frames, a, k, matches)
            if matches is None:
                matches = h
            rows[k].append(row)
            print(f"{a.scenario} {k} fork {fork+1}: whole and no-light outputs matched", flush=True)
    summary = {}
    if not a.verify_only:
        for k, members in rows.items():
            whole = [x for r in members for x in r["rounds_whole_ms"]]
            plain = [x for r in members for x in r["rounds_plain_ms"]]
            summary[k] = {"whole": bench.median_p95(whole),"plain": bench.median_p95(plain),
                          "paired_increment_median_ms": statistics.median(x-y for x,y in zip(whole,plain))}
    a.report.write_text(json.dumps({
        "scope": "production light-engine ops + adapter frames, no world generation or socket/delivery timing",
        "reference": source, "game_version": VERSION, "scenario": a.scenario,
        "radius_random_edits_seed": SCENARIOS[a.scenario], "cpu": a.cpu,
        "forks": 1 if a.verify_only else a.forks, "warmup": a.warmup, "rounds": a.rounds,
        "request_sha256": [hashlib.sha256(frame).hexdigest() for _,frame in frames],
        "exact_result_sha256": matches, "summary": summary, "process_samples": rows,
    }, indent=2) + "\n")


if __name__ == "__main__":
    main()
