#!/usr/bin/env python3
"""Bounded actual Anvil save+rescue A/B; never times an instrumented encoder."""
import argparse
import hashlib
import json
import os
from pathlib import Path
from statistics import median
import subprocess

MAIN = "calcite.world.StockAnvilJournalReuseTest"


def metrics(stdout):
    row = next(line for line in stdout.splitlines() if line.startswith("saves="))
    return dict(part.split("=", 1) for part in row.split())


def run(args):
    out = args.out.absolute()
    out.mkdir()
    work = out / "work"
    work.mkdir()
    frozen = out / "frozen-full.nbt"
    variants = {"baseline": args.baseline, "candidate": args.candidate}

    def invoke(label, variant, mode, counter=False):
        classpath = os.pathsep.join(([args.counter_overlay] if counter else [])
                                    + [args.witness, variants[variant]])
        call = ["taskset", "-c", str(args.cpu), args.java, "-ea", "-XX:-UsePerfData",
                "-Xms512m", "-Xmx768m", "-Djava.io.tmpdir=" + str(work),
                "-cp", classpath, MAIN, *map(str, mode)]
        result = subprocess.run(call, capture_output=True, text=True, timeout=180)
        (out / (label + ".log")).write_text(result.stdout + result.stderr)
        result.check_returncode()
        return result.stdout

    invoke("fixture", "baseline", ["--fixture", frozen])
    fixture_sha = hashlib.sha256(frozen.read_bytes()).hexdigest()
    counts = {}
    if args.counter_overlay:
        for v in variants:
            counts[v] = metrics(invoke("count-" + v, v, ["--sample", 8, 32, frozen], True))
            if int(counts[v]["deflates"]) < 0:
                raise ValueError("counter overlay not loaded")
        if len({r["journal_sha256"] for r in counts.values()}) != 1:
            raise ValueError("counter runs changed exact journal frames")

    trials = []
    for i in range(args.repetitions):
        for v in ("baseline", "candidate") if i % 2 == 0 else ("candidate", "baseline"):
            result = metrics(invoke(f"timing-{len(trials):02d}-{v}", v,
                                    ["--sample", args.warmup, args.saves, frozen]))
            if int(result["deflates"]) != -1:
                raise ValueError("timing must use uninstrumented classes")
            trials.append({"variant": v, **result})
    if len({r["journal_sha256"] for r in trials}) != 1:
        raise ValueError("timing runs changed exact journal frames")
    summary = {}
    for field in ("wall_ms", "cpu_ms", "allocated_bytes"):
        samples = {v: [float(r[field]) for r in trials if r["variant"] == v] for v in variants}
        base, candidate = (median(samples[v]) for v in variants)
        summary[field] = {"baseline_median": base, "candidate_median": candidate,
                          "baseline_range": [min(samples["baseline"]), max(samples["baseline"])],
                          "candidate_range": [min(samples["candidate"]), max(samples["candidate"])],
                          "reduction_percent": 100 * (base - candidate) / base if base > 0 else None}
    output = {"fixture_sha256": fixture_sha, "cpu": args.cpu,
              "warmup": args.warmup, "saves": args.saves, "counts": counts,
              "trials": trials, "summary": summary}
    (out / "results.json").write_text(json.dumps(output, indent=2) + "\n")
    print(json.dumps(summary, indent=2))


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--java", required=True)
    p.add_argument("--baseline", required=True, help="baseline runtime classpath")
    p.add_argument("--candidate", required=True, help="candidate runtime classpath")
    p.add_argument("--witness", required=True, help="test fixture classpath, before runtime classes")
    p.add_argument("--cpu", required=True, type=int)
    p.add_argument("--out", required=True, type=Path, help="new directory on the filesystem being measured")
    p.add_argument("--warmup", type=int, default=48)
    p.add_argument("--saves", type=int, default=120)
    p.add_argument("--repetitions", type=int, default=5)
    p.add_argument("--counter-overlay", help="optional identical test-only counter class directory")
    run(p.parse_args())
