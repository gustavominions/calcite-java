#!/usr/bin/env python3
"""Local current-Calx comparison, with an explicitly unchanged sealed corpus.

The current source and compiler are not mislabelled as the historical profile.
Each completed round is timed only for adapter exchange; exact hash verification
of every result follows outside that interval. No clients, listeners or network.
"""
import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import platform
import statistics
import subprocess
import sys
import time
sys.dont_write_bytecode = True

p = argparse.ArgumentParser(description=__doc__)
p.add_argument("--tools", required=True, type=Path)
p.add_argument("--historical", required=True, type=Path)
p.add_argument("--upstream", required=True, type=Path)
p.add_argument("--commit", required=True)
p.add_argument("--compiler", required=True)
p.add_argument("--native", required=True, type=Path)
p.add_argument("--receipt", required=True, type=Path)
p.add_argument("--java", required=True, type=Path)
p.add_argument("--classes", required=True, type=Path)
p.add_argument("--java-revision", required=True)
p.add_argument("--assets", required=True, type=Path)
p.add_argument("--cpu", type=int, required=True)
p.add_argument("--case", action="append", required=True)
p.add_argument("--warmup", type=int, default=150)
p.add_argument("--rounds", type=int, default=60)
p.add_argument("--forks", type=int, default=3)
p.add_argument("--report", type=Path, required=True)
a = p.parse_args()
sys.path.insert(0, str(a.tools.resolve()))
import bench_oracle as bench
from bench_hot_paths import classpath_hash, process_cpu_seconds, percentile
from reference_profiles import load_reference, require
from parity_inventory import read_sealed_cases

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def git(path, *args):
    return subprocess.check_output(["git", "-C", str(path), *args], text=True).strip()

require(all(v > 0 for v in (a.warmup,a.rounds,a.forks)), "nonpositive count")
require(a.cpu in os.sched_getaffinity(0), "invalid cpu affinity")
require(not any(os.environ.get(k) for k in ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS")), "inherited Java flags")
require(git(a.upstream,"rev-parse","HEAD")==a.commit,"current source commit differs")
require(not git(a.upstream,"status","--short","--untracked-files=no"), "current source modified")
require((a.upstream/".github/calx-min-commit").read_text().strip()==a.compiler,"compiler pin differs")
manifest,expected,_,manifest_sha=load_reference(a.historical.resolve(),"3184491e")
# Assert equal trees and seal files, independently of the source pin.
trees={}
for name in ("oracle","cases","expected"):
    old=git(a.historical,"rev-parse","HEAD:"+name)
    new=git(a.upstream,"rev-parse","HEAD:"+name)
    require(old==new, "current corpus differs: "+name)
    trees[name]=new
receipt=json.loads(a.receipt.read_text())
require(receipt["source_commit"]==a.commit and receipt["calx_commit"]==a.compiler and receipt["target"]=="src/rig/adapter.calx" and receipt["release"] is True and receipt["binary_sha256"]==sha(a.native), "native receipt differs")
require(a.compiler[:12] in receipt["calx_version"],"version mismatch")
# Use the same checked golden ordering and frame format as bench_hot_paths.
versions={}
records=[]
selected=set(a.case)
for probe in dict.fromkeys(v.split("/",1)[0] for v in a.case):
    versions[probe]=expected[probe]["probe_version"]
    cases=read_sealed_cases(a.upstream.resolve(),probe,manifest["fixture_files"])
    for ident,golden in expected[probe]["hashes"].items():
        key=f"{probe}/{ident}"
        if key not in selected:
            continue
        version,case=cases[ident]
        require(version==versions[probe] and not case.get("unordered"),"invalid fixture")
        require(case.get("system",platform.system().lower())==platform.system().lower(),"fixture platform mismatch")
        rid=len(records)+1
        frame,_=bench.pack(case,probe,rid)
        records.append((rid,key,golden,frame))
require({r[1] for r in records}==selected,"missing case")
assets={k:sha(a.assets/k) for k in ("surface.gz","carver.gz","features.gz","structures.gz","server-26.4.1.jar")}
require(sha(a.upstream/"oracle/jars/server-26.4.1.jar")==assets["server-26.4.1.jar"], "native asset differs")
java_args=["--surface-assets",str(a.assets/"surface.gz"),"--carver-assets",str(a.assets/"carver.gz")]
if "features" in versions:
    java_args += ["--features-stock-slice",str(a.assets/"features.gz"),"--structure-assets",str(a.assets/"structures.gz")]
    # Java adapter's optional verified native bundle must be passed under its existing flag.
    java_args += ["--vanilla-bundle",str(a.assets/"server-26.4.1.jar")]
aff=["taskset","-c",str(a.cpu)]
commands={
    "java":aff+[str(a.java),"-Xms512m","-Xmx512m","-cp",str(a.classes),"calcite.oracle.Main",*java_args],
    "calx":aff+[str(a.native)],
}
rows={k:[] for k in commands}
witness={}
def sample(label):
    with bench.adapter(commands[label],a.upstream) as (proc,hello,startup):
        require(all(hello["probes"].get(k)==v for k,v in versions.items()),"probe versions differ")
        def sweep():
            out=[]; case_ms={}
            start=time.perf_counter_ns()
            for rid,key,gold,frame in records:
                t=time.perf_counter_ns()
                out.append(bench.run_frame(proc,frame,rid))
                case_ms[key]=(time.perf_counter_ns()-t)/1e6
            elapsed=(time.perf_counter_ns()-start)/1e6
            # Hash every frame outside round timing. Preserve raw payload bytes, compare exact
            # bytes (not just hashes) across all forks/implementations, canonical JSON semantics.
            for (_,key,gold,_),(header,blobs) in zip(records,out):
                h=bench.digest(header,blobs)
                require(h==gold,f"{label}/{key}: expected {gold}, got {h}")
                old=witness.setdefault(key,(header,blobs))
                require(old==(header,blobs),f"{key}: exact header/payload mismatch")
            print(label, "sweep", round(elapsed,3), "ms", {k:round(v,3) for k,v in case_ms.items()},flush=True)
            return elapsed, case_ms
        cold,cold_cases=sweep()
        warm=[sweep() for _ in range(a.warmup)]
        cpu0=process_cpu_seconds(proc.pid)
        timed_rows=[sweep() for _ in range(a.rounds)]
        timed=[r[0] for r in timed_rows]
        cpu1=process_cpu_seconds(proc.pid)
        final,final_cases=sweep()
        return {"startup_ms":startup/1e6,"cold_round_ms":cold,"cold_case_ms":cold_cases,"warmup_ms":[r[0] for r in warm],"warmup_case_ms":[r[1] for r in warm],
                "round_ms":timed,"round_case_ms":[r[1] for r in timed_rows],"final_verified_round_ms":final,"final_case_ms":final_cases,
                "median_ms":statistics.median(timed),"p95_ms":percentile(timed,.95),"p99_ms":percentile(timed,.99),
                "cpu_ms_per_measured_round":(cpu1-cpu0)*1000/a.rounds,
                "peak_rss_kib":bench.linux_peak_kib(proc.pid),"about":hello.get("about",{})}
for n in range(a.forks):
    for label in tuple(commands)[::1 if n%2==0 else -1]:
        row=sample(label); rows[label].append(row)
        print(f"{label} fork {n+1}: cold={row['cold_round_ms']:.3f} ms p50={row['median_ms']:.3f} p95={row['p95_ms']:.3f} cpu={row['cpu_ms_per_measured_round']:.3f}", flush=True)
report={"comparison":"current original Calcite release oracle vs Java, identical sealed frames; not TPS",
        "java_revision":a.java_revision,"java_version":subprocess.check_output([str(a.java),"-version"],stderr=subprocess.STDOUT,text=True).strip(),
        "java_classpath_sha256":classpath_hash([a.classes]),
        "original_source":a.commit,"original_compiler":a.compiler,"native_receipt":receipt,
        "historical_reference":manifest["source_commit"],"historical_manifest_sha256":manifest_sha,"identical_corpus_trees":trees,
        "assets_sha256":assets,"cpu_affinity":a.cpu,"platform":platform.platform(),"warmup":a.warmup,"rounds":a.rounds,"forks":a.forks,
        "case_order":[r[1] for r in records],"probe_versions":versions,
        "input_sha256":hashlib.sha256(b"".join(r[3] for r in records)).hexdigest(),
        "output_sha256":{r[1]:r[2] for r in records},"payload_bytes":{key:sum(map(len,data[1])) for key,data in witness.items()},
        "exact_result_frames":len(records)*(a.warmup+a.rounds+2)*a.forks*len(commands),
        "measurements":{}}
for label,observations in rows.items():
    times=[t for r in observations for t in r["round_ms"]]
    report["measurements"][label]={"median_ms":statistics.median(times),"p95_ms":percentile(times,.95),"p99_ms":percentile(times,.99),
      "median_cpu_ms_per_round":statistics.median(r["cpu_ms_per_measured_round"] for r in observations),
      "median_startup_ms":statistics.median(r["startup_ms"] for r in observations),"median_cold_round_ms":statistics.median(r["cold_round_ms"] for r in observations),
      "fork_median_ms":[r["median_ms"] for r in observations],"processes":observations}
report["java_to_calx_elapsed_ratio"]=report["measurements"]["java"]["median_ms"]/report["measurements"]["calx"]["median_ms"]
a.report.write_text(json.dumps(report,indent=2)+"\n")
print("java / calx elapsed ratio =",report["java_to_calx_elapsed_ratio"])
