#!/usr/bin/env python3
"""Compare disjoint full-height stock Overworld groups, with the same workload per worker count."""
import argparse
import hashlib
import json
import os
import pathlib
import re
import statistics
import subprocess

MODES = {"batch", "progressive", "anchor", "anchor-reuse"}
RAW_NAMES = ("packet", "frame", "terrain_nbt", "entity_nbt", "poi_nbt", "reload_packet")
METRICS = ("wall_s", "proc_cpu_s", "worker_cpu_s", "allocated_worker_B_per_center",
    "gc_collection_ms", "gc_count", "peak_rss_kib_including_setup", "centers_per_s",
    "first_s", "p50_s", "p95_s", "p99_s")

def parse_cpus(spec):
    out=set()
    for s in spec.split(","):
        lo,*rest=s.split("-")
        a=int(lo);b=int(rest[0]) if rest else a
        if len(rest)>1 or min(a,b)<0 or b<a:raise ValueError("invalid CPU range")
        out.update(range(a,b+1))
    return out

def classpath_fingerprints(cp):
    result=[]
    for path in [pathlib.Path(x).resolve() for x in cp.split(os.pathsep)]:
        h=hashlib.sha256()
        if path.is_file():h.update(hashlib.sha256(path.read_bytes()).digest())
        else:
            if not path.is_dir():raise ValueError(f"missing classpath {path}")
            for f in sorted(p for p in path.rglob("*") if p.is_file()):
                h.update(f.relative_to(path).as_posix().encode()+b"\x00")
                with f.open("rb") as r:h.update(hashlib.file_digest(r,"sha256").digest())
        result.append({"path":str(path),"sha256":h.hexdigest()})
    return result

def decode_records(path,expected,fields):
    if not path.is_dir():raise ValueError(f"missing witness {path}")
    result={}
    for f in sorted(path.glob("*.bin")):
        # Preserve lengths: a truncated/concatenated file cannot pass this check.
        data=memoryview(f.read_bytes());parts=[]
        while data:
            if len(data)<4:raise ValueError(f"truncated length: {f}")
            n=int.from_bytes(data[:4],"big")
            if len(data)<n+4:raise ValueError(f"truncated field: {f}")
            parts.append(bytes(data[4:4+n]));data=data[4+n:]
        if len(parts)!=fields:raise ValueError(f"{f}: expected {fields} fields")
        result[f.name]=parts
    if set(result)!=expected:raise ValueError("wrong witness positions")
    return result

def summarize(out,manifest):
    n=manifest["groups"]*manifest["span"]**2;span=manifest["span"]
    expected={f"{g*64-3+x}_{z-1}.bin" for g in range(manifest["groups"]) for x in range(span) for z in range(span)}
    raw_ref=logical_ref=None;results={}
    for run in manifest["runs"]:
        p=out/run["dir"]
        logical=decode_records(p/"exact",expected,8);raw=decode_records(p/"raw",expected,len(RAW_NAMES))
        if logical_ref is None:logical_ref=logical;raw_ref=raw
        if logical!=logical_ref:
            raise ValueError(f"{run['dir']}: logical mismatch: {[k for k in expected if logical[k]!=logical_ref[k]]}")
        diff={key:sum(raw[name][i]!=raw_ref[name][i] for name in expected) for i,key in enumerate(RAW_NAMES)}
        if diff["packet"] or diff["frame"] or diff["reload_packet"]:
            raise ValueError(f"{run['dir']}: packet/frame differs: inspect compound order before reporting any timing")
        text=(out/(run["dir"]+".log")).read_text()
        line=[s for s in text.splitlines() if s.startswith("result ")]
        if len(line)!=1:raise ValueError(f"{run['dir']}: missing result")
        record=dict(re.findall(r"([A-Za-z0-9_]+)=([^ ]+)",line[0]))
        if int(record["centers"])!=n or int(record["workers"])!=run["workers"] or record["mode"]!=run["mode"]:raise ValueError("wrong measured workload")
        key=(run["mode"],run["workers"]);results.setdefault(key,[]).append(record)
        print(f"{run['dir']}: {n}/{n} centers exact, raw field diffs={diff}; {line[0]}")
    print("\nMedians across independent runs; p95/p99 are nearest ranks within each run, all requests submitted at t0.")
    for p in sorted(manifest["workers"]):
        for m in ("baseline",manifest["candidate"]):
            rows=results[(m,p)]
            v={k:statistics.median(float(r[k]) for r in rows) for k in METRICS}
            t1=statistics.median(float(r["wall_s"]) for r in results[(m,1)]) if 1 in manifest["workers"] else float("nan")
            print(json.dumps({"mode":m,"workers":p,"scaling_over_1_worker":t1/v["wall_s"],**v},sort_keys=True))

def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument("out",type=pathlib.Path)
    p.add_argument("--classes");p.add_argument("--assets",type=pathlib.Path)
    p.add_argument("--java",default="java");p.add_argument("--cpus");p.add_argument("--heap",default="2g")
    p.add_argument("--groups",type=int,default=6);p.add_argument("--span",type=int,default=5);p.add_argument("--workers",default="1,2,3,6")
    p.add_argument("--forks",type=int,default=2,help="forks per mode; 1 is a correctness smoke, not stable timing")
    p.add_argument("--seed",type=int,default=42);p.add_argument("--candidate",choices=sorted(MODES),default="batch")
    p.add_argument("--summary-only",action="store_true");a=p.parse_args();out=a.out.resolve()
    if a.summary_only:
        summarize(out,json.loads((out/"metadata.json").read_text()));return
    if not a.classes or not a.assets or not a.cpus:p.error("provide --classes, --assets and known-idle --cpus")
    workers=sorted(set(int(x) for x in a.workers.split(",")))
    pinned=parse_cpus(a.cpus)
    if not workers or min(workers)<1 or max(workers)>min(a.groups,6,len(pinned)):p.error("worker counts exceed limit or CPU allocation")
    if not pinned.issubset(os.sched_getaffinity(0)):p.error("CPU outside allowed affinity")
    if not 1<=a.groups<=12 or not 1<=a.span<=5 or not 1<=a.forks<=8:p.error("groups 1..12, span 1..5, forks 1..8")
    assets=a.assets.resolve();out.mkdir(exist_ok=False,parents=True)
    # Same allowed CPUs for all fork counts: isolates executor scaling, without
    # quietly changing the VM's GC/JIT thread configuration across tests.
    java_version=subprocess.run([a.java,"-version"],check=True,capture_output=True,text=True).stderr
    asset_hashes={}
    for name in ("surface.gz","carver.gz","features.gz","server-26.4.1.jar"):
        with (assets/name).open("rb") as r:asset_hashes[name]=hashlib.file_digest(r,"sha256").hexdigest()
    runs=[]
    for n in workers:
        for i in range(a.forks):
            order=["baseline",a.candidate] if i%2==0 else [a.candidate,"baseline"]
            for mode in order:runs.append({"dir":f"w{n}-{mode}-{i+1}","workers":n,"mode":mode})
    manifest={"workers":workers,"groups":a.groups,"span":a.span,"candidate":a.candidate,"seed":a.seed,"cpu_affinity":a.cpus,"fixed_heap":a.heap,"java_version":java_version,"classpath":classpath_fingerprints(a.classes),"asset_sha256":asset_hashes,"runs":runs,
              "storage":subprocess.check_output(["findmnt","-T",str(out),"-o","SOURCE,FSTYPE,TARGET"],text=True)}
    (out/"metadata.json").write_text(json.dumps(manifest,indent=2)+"\n")
    for run in runs:
        dst=out/run["dir"]
        cmd=["taskset","-c",a.cpus,a.java,"-XX:-UsePerfData","-XX:+UseSerialGC","-Xms"+a.heap,"-Xmx"+a.heap,f"-Xlog:gc:file={dst}.gc.log","-cp",a.classes,
             "calcite.world.OverworldWorkerScalingBench",run["mode"],str(dst),str(assets),str(a.groups),str(a.span),str(run["workers"]),str(a.seed)]
        print("running",run["dir"],flush=True)
        with (out/(run["dir"]+".log")).open("x") as f:subprocess.run(cmd,stdout=f,stderr=subprocess.STDOUT,check=True)
    summarize(out,manifest)

if __name__=="__main__":main()
