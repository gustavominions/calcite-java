#!/usr/bin/env python3
"""Opt-in same-workload paired non-inferiority gate for region barrier tail latency.

Baseline and candidate must include the SAME compiled RegionBenchmark harness, or supply its
test-classes directory to both paths using the platform classpath separator. Run on an idle,
dedicated host. Never use this Java-vs-Java benchmark as evidence of full-server parity.
"""
import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import random
import statistics
import subprocess
import sys
import zipfile

HARNESS = "calcite/runtime/RegionBenchmark.class"

def harness_hash(cp):
    for raw in cp.split(os.pathsep):
        path = Path(raw)
        if path.is_dir() and (path / HARNESS).is_file():
            return hashlib.sha256((path / HARNESS).read_bytes()).hexdigest()
        if path.is_file() and zipfile.is_zipfile(path):
            with zipfile.ZipFile(path) as z:
                if HARNESS in z.namelist():
                    return hashlib.sha256(z.read(HARNESS)).hexdigest()
    raise ValueError("missing RegionBenchmark class on a classpath")

def interval(ratios, alpha):
    """Exact sign-test order-statistic interval for median paired ratio."""
    xs = sorted(ratios)
    n = len(xs)
    if n < 9 or any(not math.isfinite(v) or v <= 0 for v in xs):
        raise ValueError("need at least nine finite, positive paired ratios")
    k = 0
    while k < n // 2 and 2 * sum(math.comb(n, i) for i in range(k + 1)) / (2 ** n) <= alpha:
        k += 1
    if not k:
        raise ValueError("too few pairs for the requested confidence")
    return xs[k - 1], xs[n - k]

def decide(pairs, margin):
    if not math.isfinite(margin) or not 0 <= margin <= 1:
        raise ValueError("margin must be between 0 and 1")
    cells = {}
    for stat in ("p95_ms", "p99_ms"):
        ratios = [float(cs[stat]) / float(bs[stat]) for bs, cs in pairs]
        # Bonferroni for two two-sided intervals, 0.05 family-wise error.
        lo, hi = interval(ratios, 0.025)
        state = "regression" if lo > 1+margin else "pass" if hi <= 1+margin else "inconclusive"
        cells[stat] = {"median_ratio": statistics.median(ratios), "lo": lo, "hi": hi, "state": state}
    states = {v["state"] for v in cells.values()}
    return ("regression" if "regression" in states else "inconclusive" if "inconclusive" in states else "pass"), cells

def run_one(java, cp, opts):
    command = [java, "-cp", cp, "calcite.runtime.RegionBenchmark", str(opts.workers),
               str(opts.regions), str(opts.rounds), str(opts.work)]
    proc = subprocess.run(command, check=True, capture_output=True, text=True, timeout=opts.timeout)
    for line in reversed(proc.stdout.splitlines()):
        if line.startswith("workers="):
            result = dict(p.split("=", 1) for p in line.split())
            assert all(k in result for k in ("workers","regions","rounds","arithmetic_iterations","cpus","checksum","p95_ms","p99_ms"))
            return result
    raise ValueError("benchmark emitted no result row")

def self_test():
    def pairs(r):
        return [({"p95_ms":10,"p99_ms":20},{"p95_ms":10*v,"p99_ms":20*v}) for v in r]
    assert decide(pairs([1.30]*12),.10)[0] == "regression"
    assert decide(pairs([1.00]*12),.10)[0] == "pass"
    assert decide(pairs([.95]*6+[1.30]*6),.10)[0] == "inconclusive"
    assert decide(pairs([1.00]*11+[10.00]),.10)[0] == "pass"
    print("Scheduler gate: self-tests passed")

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--self-test",action="store_true")
    p.add_argument("--baseline");p.add_argument("--candidate")
    p.add_argument("--java", default="java")
    p.add_argument("--workers",type=int,default=4);p.add_argument("--regions",type=int,default=64)
    p.add_argument("--rounds",type=int,default=1000);p.add_argument("--work",type=int,default=30000)
    p.add_argument("--pairs",type=int,default=12);p.add_argument("--margin",type=float,default=.10)
    p.add_argument("--seed",type=int,default=10991);p.add_argument("--timeout",type=float,default=300)
    p.add_argument("--report",type=Path)
    opts=p.parse_args()
    if opts.self_test:
        self_test();return 0
    if not opts.baseline or not opts.candidate or not 9<=opts.pairs<=100 or opts.rounds<100:
        p.error("supply both classpaths, 9..100 pairs, and at least 100 measured ticks")
    hashes=[harness_hash(cp) for cp in [opts.baseline,opts.candidate]]
    if hashes[0]!=hashes[1]:
        p.error("benchmark harnesses differ: use the same test-classes harness on both classpaths")
    same = None
    order=[i%2 for i in range(opts.pairs)]
    random.Random(opts.seed).shuffle(order)
    pairs=[]
    for first in order:
        results=[None,None]
        for index in (first,1-first):
            results[index]=r=run_one(opts.java,(opts.baseline,opts.candidate)[index],opts)
            workload=tuple(r[k] for k in ("workers","regions","rounds","arithmetic_iterations","cpus","checksum"))
            if same is None:same=workload
            if workload!=same:raise ValueError("workload, CPU count or checksum differs; refusing timing comparison")
        pairs.append(results)
    state, cells=decide(pairs,opts.margin)
    print("Java scheduler gate:",state, json.dumps(cells,sort_keys=True))
    if opts.report:
        report={"state":state,"pairs":pairs,"first_in_pair":order,"tail_ratio_intervals":cells,
                "margin":opts.margin,"harness_sha256":hashes[0],"java":subprocess.run([opts.java,"-version"],capture_output=True,text=True).stderr,
                "note":"Process-wide elapsed CPU and GC deltas; Java scheduler only. Requires isolated machine for inference."}
        opts.report.write_text(json.dumps(report,indent=2)+"\n",encoding="utf-8")
    return {"pass":0,"regression":1,"inconclusive":2}[state]

if __name__=="__main__":
    try: sys.exit(main())
    except (ValueError,OSError,subprocess.SubprocessError,KeyError,ZeroDivisionError,AssertionError) as e:
        print("Scheduler gate refused:",e,file=sys.stderr);sys.exit(2)
