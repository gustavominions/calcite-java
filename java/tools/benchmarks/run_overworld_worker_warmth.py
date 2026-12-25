#!/usr/bin/env python3
"""Bounded cold/warm diagnostic for 1 vs 2 worker anchor-reuse scaling."""
import argparse
import hashlib
import json
import os
import pathlib
import re
import statistics
import subprocess

from run_overworld_worker_scaling import parse_cpus, classpath_fingerprints, decode_records, RAW_NAMES, METRICS

def summary(out,manifest):
    ref=raw_ref=None
    expected={f"{g*64-3+x}_{z-1}.bin" for g in range(manifest["groups"]) for x in range(manifest["span"]) for z in range(manifest["span"])}
    results={}
    for run in manifest["runs"]:
        dst=out/run["dir"]
        logical=decode_records(dst/"exact",expected,8)
        raw=decode_records(dst/"raw",expected,len(RAW_NAMES))
        if ref is None:ref,raw_ref=logical,raw
        if ref!=logical:raise ValueError(f"{run['dir']}: logical field mismatch")
        diff={k:sum(raw[n][i]!=raw_ref[n][i] for n in expected) for i,k in enumerate(RAW_NAMES)}
        if diff["packet"] or diff["frame"] or diff["reload_packet"]:raise ValueError(f"{run['dir']}: raw packet/frame/reload differences")
        text=(out/(run["dir"]+".log")).read_text();result=re.findall(r"(?m)^result mode=.*",text)
        if len(result)!=1:raise ValueError("missing result")
        v=dict(re.findall(r"([A-Za-z0-9_]+)=([^ ]+)",result[0]))
        if int(v["centers"])!=len(expected) or int(v["workers"])!=run["workers"] or v["mode"]!=manifest["mode"]:raise ValueError("wrong workload")
        key=(run["phase"],run["workers"]);results.setdefault(key,[]).append(v)
        print(f"{run['dir']}: {len(expected)}/{len(expected)} exact, raw field diffs={diff}; {result[0]}")
        for line in text.splitlines():
            if line.startswith(("warmup_result ","warmup_cleanup ","warmup_lane ","lane ")): print(f"  {line}")
    for phase in ("cold","warm"):
        for n in (1,2):
            rows=results[(phase,n)]; base=results[(phase,1)]
            v={k:statistics.median(float(r[k]) for r in rows) for k in (*METRICS,"jit_compilation_ms")}
            t=statistics.median(float(r["wall_s"]) for r in base)
            print(json.dumps({"phase":phase,"workers":n,"forks":len(rows),"scaling_over_1_worker":t/v["wall_s"],**v},sort_keys=True))

def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument("out",type=pathlib.Path)
    p.add_argument("--classes");p.add_argument("--assets",type=pathlib.Path)
    p.add_argument("--java",default="java");p.add_argument("--cpus");p.add_argument("--heap",default="2304m")
    p.add_argument("--warm-groups",type=int,default=2);p.add_argument("--warm-span",type=int,default=3)
    p.add_argument("--warm-forks",type=int,default=2);p.add_argument("--summary-only",action="store_true")
    p.add_argument("--mode",choices=["baseline","batch","progressive","anchor","anchor-reuse"], default="anchor-reuse")
    a=p.parse_args();out=a.out.resolve()
    if a.summary_only:summary(out,json.loads((out/"metadata.json").read_text()));return
    if not a.classes or not a.assets or not a.cpus:p.error("provide --classes, --assets, --cpus")
    cpus=parse_cpus(a.cpus)
    if len(cpus)!=2 or not cpus.issubset(os.sched_getaffinity(0)):p.error("choose two allowed, otherwise idle CPUs")
    if not 2<=a.warm_groups<=6 or not 1<=a.warm_span<=5 or not 1<=a.warm_forks<=3:p.error("warm groups 2..6, span 1..5, forks 1..3")
    out.mkdir(exist_ok=False,parents=True);assets=a.assets.resolve()
    asset_hashes={}
    for name in ("surface.gz","carver.gz","features.gz","server-26.4.1.jar"):
        with (assets/name).open("rb") as f:asset_hashes[name]=hashlib.file_digest(f,"sha256").hexdigest()
    # Cold pilots once each; warm executor-count order alternates 2,1 then 1,2.
    runs=[{"dir":f"cold-w{n}-1","phase":"cold","workers":n,"warm_groups":0} for n in (1,2)]
    for i in range(a.warm_forks):
        for n in (2,1) if i%2==0 else (1,2):
            runs.append({"dir":f"warm-w{n}-{i+1}","phase":"warm","workers":n,"warm_groups":a.warm_groups})
    manifest={"mode":a.mode,"groups":2,"span":5,"seed":42,"warm_seed":43,"warm_group_offset":64,"warm_origin_z":-1025,"warm_span":a.warm_span,"warm_groups":a.warm_groups,
              "cpu_affinity":a.cpus,"fixed_heap":a.heap,"java_version":subprocess.run([a.java,"-version"],capture_output=True,text=True,check=True).stderr,
              "classpath":classpath_fingerprints(a.classes),"asset_sha256":asset_hashes,"runs":runs,
              "storage":subprocess.check_output(["findmnt","-T",str(out),"-o","SOURCE,FSTYPE,TARGET"],text=True)}
    (out/"metadata.json").write_text(json.dumps(manifest,indent=2)+"\n")
    for run in runs:
        dst=out/run["dir"]
        cmd=["taskset","-c",a.cpus,a.java,"-XX:-UsePerfData","-XX:+UseSerialGC","-Xms"+a.heap,"-Xmx"+a.heap,
             f"-Xlog:gc:file={dst}.gc.log","-cp",a.classes,"calcite.world.OverworldWorkerScalingBench",
             a.mode,str(dst),str(assets),"2","5",str(run["workers"]),"42",str(run["warm_groups"]),str(a.warm_span)]
        print("running",run["dir"],flush=True)
        with (out/(run["dir"]+".log")).open("x") as f:subprocess.run(cmd,stdout=f,stderr=subprocess.STDOUT,check=True)
    summary(out,manifest)

if __name__=="__main__":main()
