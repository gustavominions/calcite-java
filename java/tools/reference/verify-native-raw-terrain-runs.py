#!/usr/bin/env python3
"""Verify the raw filled writer through the actual pinned native adapter.
Optional isolated A/B: the same two raw terrain frames as the project benchmark.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import statistics
import sys
import time
sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import bench_oracle as bench

NATIVE_SHA = "563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d"
INPUT_SHA = "cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321"
CASES = ("amplified-origin", "overworld-origin", "large_biomes-origin",
         "caves-origin", "floating_islands-origin", "nether-origin",
         "end-origin", "overworld-repeated", "level-tall-overworld",
         "level-short-nether", "aquifers-0", "aquifers-3", "overworld-far")

def require(ok, msg):
    if not ok:
        raise RuntimeError(msg)

def hash_file(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()

def process_cpu(pid):
    parts = Path(f"/proc/{pid}/stat").read_text().rsplit(")", 1)[1].split()
    return (int(parts[11])+int(parts[12]))/os.sysconf("SC_CLK_TCK")

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--upstream", type=Path, required=True)
    p.add_argument("--native", type=Path, required=True)
    p.add_argument("--classpath", type=Path, action="append", required=True)
    p.add_argument("--surface-assets", type=Path, required=True)
    p.add_argument("--carver-assets", type=Path, required=True)
    p.add_argument("--report", type=Path, help="Only when CPU isolation is available; 6-fork timed A/B")
    p.add_argument("--warmup", type=int, default=150)
    p.add_argument("--rounds", type=int, default=60)
    a = p.parse_args()
    require(hash_file(a.native)==NATIVE_SHA, "pinned native binary changed")
    cases = {c["id"]: c for c in json.loads((a.upstream/"cases/terrain/generated.json").read_text())["cases"]}
    golden = json.loads((a.upstream/"expected/26.4.1/terrain.json").read_text())["hashes"]
    records = [(i,key,bench.pack(cases[key],"terrain",i)[0]) for i,key in enumerate(CASES,1)]
    java = ["java","-Xms512m","-Xmx512m","-cp",os.pathsep.join(str(x.resolve()) for x in a.classpath)]
    command = ["calcite.oracle.Main","--surface-assets",str(a.surface_assets.resolve()),"--carver-assets",str(a.carver_assets.resolve())]
    commands = {"native":[str(a.native.resolve())], "default":java+command,
                "scalar":["java","-Dcalcite.referenceRawTerrainRunPairs=false",*java[1:],*command],
                "direct":["java","-Dcalcite.referenceRawTerrainRunPairs=true",*java[1:],*command]}
    def launch(variant):
        return bench.adapter(commands[variant],a.upstream)
    def sweep(proc,chosen):
        return [bench.run_frame(proc,frame,i) for i,_,frame in chosen]
    def verify(rows,chosen):
        for (_,key,_),row in zip(chosen,rows):
            require(bench.digest(*row)==golden[key],f"sealed native {key} differs")
    with launch("native") as (proc,hello,_):
        require(hello["probes"].get("terrain")==1,"native terrain version")
        expected=sweep(proc,records)
        verify(expected,records)
    for v in ("default","scalar","direct"):
        with launch(v) as (proc,hello,_):
            require(hello["probes"].get("terrain")==1,"Java terrain version")
            rows=sweep(proc,records)
            require(rows==expected,f"{v}: actual binary frame differs")
            verify(rows,records)
        print(v,len(rows),"exact actual native terrain frames",flush=True)
    payload=sum(sum(len(b) for b in blobs) for _,blobs in expected)
    print("verified",len(records),"sealed cases",payload,"binary bytes",
          hashlib.sha256(b"".join(b for _,blobs in expected for b in blobs)).hexdigest(),flush=True)
    if not a.report:
        return
    require(os.sched_getaffinity(0)=={8},"pin with taskset -c 8")
    require(a.warmup>0 and a.rounds>0,"positive warmup/rounds")
    chosen=records[:2];answer=expected[:2]
    require(hashlib.sha256(b"".join(f for _,_,f in chosen)).hexdigest()==INPUT_SHA,"pinned pair input")
    require(sum(sum(len(b) for b in blobs) for _,blobs in answer)==56976,"pinned output size")
    results=[]
    for variant in ("scalar","direct","direct","scalar","scalar","direct"):
        with launch(variant) as (proc,hello,_):
            require(hello["probes"].get("terrain")==1,"terrain version")
            for _ in range(a.warmup):
                require(sweep(proc,chosen)==answer,"warmup frame mismatch")
            elapsed=[]
            cpu0=process_cpu(proc.pid)
            for _ in range(a.rounds):
                start=time.perf_counter_ns()
                rows=sweep(proc,chosen)
                elapsed.append(time.perf_counter_ns()-start)
                require(rows==answer,"timed native frame mismatch")
            cpu=(process_cpu(proc.pid)-cpu0)*1000/a.rounds
            require(sweep(proc,chosen)==answer,"post timing mismatch")
        results.append({"variant":variant,"round_ns":elapsed,"process_cpu_ms_per_sweep":cpu})
        print(variant,"p50 ms",statistics.median(elapsed)/1e6,"CPU ms",cpu,flush=True)
    a.report.write_text(json.dumps({"input_sha256":INPUT_SHA,"expected_payload_bytes":56976,
        "warmup":a.warmup,"rounds":a.rounds,"results":results},indent=2)+"\n")

if __name__=="__main__":
    main()
