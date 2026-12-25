#!/usr/bin/env python3
"""Independent stationary stock tick owner ABBA, or two matching forks of present revision."""
import argparse
import csv
import filecmp
import hashlib
import json
import math
import os
import pathlib
import re
import statistics
import subprocess

WITNESSES=("packet","held","reopened")
FIELDS=("tick_ns","owner_cycle_ns","owner_cpu_ns","owner_alloc_B")
def digest(f):
    with f.open("rb") as fp:return hashlib.file_digest(fp,"sha256").hexdigest()
def cp_hashes(cp):
    out=[]
    for x in cp.split(os.pathsep):
        p=pathlib.Path(x).resolve();h=hashlib.sha256()
        if p.is_dir():
            for f in sorted(x for x in p.rglob("*") if x.is_file()):
                h.update(f.relative_to(p).as_posix().encode()+b"\0")
                h.update(bytes.fromhex(digest(f)))
        elif p.is_file():h.update(bytes.fromhex(digest(p)))
        else:raise ValueError(f"missing classpath: {p}")
        out.append({"role":str(p),"sha256":h.hexdigest()})
    return out
def parse(line):
    return dict(re.findall(r"([A-Za-z0-9_]+)=([^ ]+)",line))
def q(values,p):
    return sorted(values)[math.ceil(len(values)*p)-1]
def verify(out,manifest):
    reference=None;refconfig=None;refcounts=None;metrics={}
    for run in manifest["runs"]:
        name=run["dir"];path=out/name;text=(out/(name+".log")).read_text()
        config=parse(re.search(r"(?m)^config .*$",text).group())
        result=parse(re.search(r"(?m)^result .*$",text).group())
        cfg={k:config[k] for k in ("saved_fixture_columns","live_full","block_ticking","entity_ticking","synthetic_peers","view","simulation","generated","warm_ticks","measured_ticks","warm_packets","game_time_start","game_time_end","admission_witness")}
        counts={k:result[k] for k in ("cycles","generated","publications","packets","packet_bytes")}
        if int(counts["cycles"])!=manifest["ticks"] or int(counts["generated"])!=0:raise ValueError("wrong measured scope")
        if reference is None: reference=path;refconfig=cfg;refcounts=counts
        if cfg!=refconfig or counts!=refcounts:raise ValueError("fixture/admission order/packet counts differ "+name)
        for w in WITNESSES:
            f=path/(w+"-witness.bin")
            if not filecmp.cmp(f,reference/(w+"-witness.bin"),shallow=False) or digest(f)!=result[w+"_witness"]:
                raise ValueError(f"{name}: {w} differs")
        with (path/"ticks.csv").open() as fp:rows=[{k:int(v) for k,v in r.items()} for r in csv.DictReader(fp)]
        if len(rows)!=manifest["ticks"] or [r["tick"] for r in rows]!=list(range(manifest["ticks"])):raise ValueError("invalid sample count")
        for k,w in (("publications","publications"),("packets","packets"),("bytes","packet_bytes")):
            if sum(r[k] for r in rows)!=int(result[w]):raise ValueError("invalid cycle counts")
        value={k:{name:q([row[k] for row in rows],p) for name,p in (("p50",.50),("p95",.95),("p99",.99),("max",1.0))} for k in FIELDS}
        metrics.setdefault(run["mode"],[]).append(value)
        print(f"{name}: 3/3 full witness files equal; {text}",end="")
    for mode,values in metrics.items():
        print(mode,"median of fork quantiles (ns or bytes)",json.dumps({f:{q:statistics.median(x[f][q] for x in values) for q in ("p50","p95","p99","max")} for f in FIELDS},sort_keys=True))
def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("out",type=pathlib.Path);p.add_argument("--old-classpath");p.add_argument("--new-classpath")
    p.add_argument("--java",default="java");p.add_argument("--features",type=pathlib.Path);p.add_argument("--cpus");p.add_argument("--heap",default="1536m")
    p.add_argument("--warm",type=int,default=128);p.add_argument("--ticks",type=int,default=640);p.add_argument("--summary-only",action="store_true")
    a=p.parse_args();out=a.out.resolve()
    if a.summary_only:verify(out,json.loads((out/"metadata.json").read_text()));return
    if not a.new_classpath or not a.features or not a.cpus:p.error("explicit --new-classpath, --features and two otherwise idle --cpus required")
    cpus={int(i) for i in a.cpus.split(",")}
    if len(cpus)!=2 or not cpus.issubset(os.sched_getaffinity(0)):p.error("use two distinct allowed CPUs")
    if not 0<=a.warm<=1200 or not 1<=a.ticks<=2000:p.error("bounded warm and tick counts")
    out.mkdir(exist_ok=False,parents=True)
    classpaths={"new":a.new_classpath}
    if a.old_classpath:classpaths["old"]=a.old_classpath
    runs=[{"mode":m,"dir":d} for m,d in (("old","a1"),("new","b1"),("new","b2"),("old","a2")) if m in classpaths]
    manifest={"classpaths":{m:cp_hashes(cp) for m,cp in classpaths.items()},"features_sha256":digest(a.features.resolve()),"java_version":subprocess.run([a.java,"-version"],capture_output=True,text=True,check=True).stderr,"heap":a.heap,"cpu_affinity":a.cpus,"warm":a.warm,"ticks":a.ticks,"storage":subprocess.check_output(["findmnt","-T",str(out),"-o","SOURCE,FSTYPE,TARGET"],text=True),"runs":runs}
    (out/"metadata.json").write_text(json.dumps(manifest,indent=2)+"\n")
    for run in runs:
        path=out/run["dir"]
        cmd=["taskset","-c",a.cpus,a.java,"-XX:-UsePerfData","-XX:+UseSerialGC","-Xms"+a.heap,"-Xmx"+a.heap,
             f"-Xlog:gc:file={path}.gc.log","-cp",classpaths[run["mode"]],"calcite.runtime.StationaryStockTickOwnerBench",str(path),str(a.features.resolve()),str(a.warm),str(a.ticks)]
        print("running",run["dir"],flush=True)
        with (out/(run["dir"]+".log")).open("x") as f:subprocess.run(cmd,stdout=f,stderr=subprocess.STDOUT,check=True)
    verify(out,manifest)
if __name__=="__main__":main()
