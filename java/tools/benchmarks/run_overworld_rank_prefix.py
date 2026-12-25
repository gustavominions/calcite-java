#!/usr/bin/env python3
"""Cold A/B/B/A of 25 fresh stock Overworld centers. Requires compiled JDK 21 classes and verified assets.
No refetch or publication; keep the nonempty output directory to audit raw and canonical witnesses.
"""
import argparse
import hashlib
import pathlib
import re
import shutil
import statistics
import subprocess

CASES = (("baseline","a1"),("batch","b1"),("batch","b2"),("baseline","a2"))
RAW_FIELDS = ("packet","frame","terrain document","entity sidecar","poi sidecar","reload packet")

def records(path):
    rows = {}
    for f in sorted(path.glob("*.bin")):
        buf = memoryview(f.read_bytes())
        fields = []
        while buf:
            if len(buf) < 4:
                raise ValueError(f"truncated header in {f}")
            size = int.from_bytes(buf[:4], "big")
            if len(buf) < 4+size:
                raise ValueError(f"truncated field in {f}")
            fields.append(bytes(buf[4:4+size]))
            buf = buf[4+size:]
        rows[f.name] = fields
    if len(rows) != 25:
        raise ValueError(f"expected 25 centers in {path}; found {len(rows)}")
    return rows

def summarize(out,candidate):
    cases=[(candidate if mode=="batch" else mode,r) for mode,r in CASES]
    ref=records(out/"a1"/"exact"); raw_ref=records(out/"a1"/"raw")
    metrics={"baseline":[],candidate:[]}
    for mode,r in cases:
        rr=out/r; data=records(rr/"exact"); raw=records(rr/"raw")
        if any(len(v)!=8 for v in data.values()): raise ValueError(f"{r}: malformed canonical witness")
        if data != ref: raise ValueError(f"{r}: logical bytes differ at {[k for k in ref if ref[k]!=data.get(k)]}")
        if raw.keys()!=raw_ref.keys() or any(len(v)!=len(RAW_FIELDS) for v in raw.values()): raise ValueError(f"{r}: malformed raw witness")
        diff={field:sum(v[i]!=raw_ref[k][i] for k,v in raw.items()) for i,field in enumerate(RAW_FIELDS)}
        text=(out/f"{r}.log").read_text()
        lines=[s for s in text.splitlines() if s.startswith("result mode=")]
        if len(lines)!=1:raise ValueError(f"missing result in {r}.log")
        s=dict(re.findall(r"([A-Za-z0-9_]+)=([^ ]+)",lines[0]))
        if s["mode"]!=mode or int(s["centers"])!=25:raise ValueError(f"{r} unexpected workload")
        if any(diff[k] for k in ("packet","frame","reload packet")):
            raise ValueError(f"{r}: raw packet/frame/reload bytes differ; inspect block-entity NBT before attributing")
        metrics[mode].append(s)
        print(f"{r}: 25/25 canonical witnesses exact; raw field mismatches: {diff}; {lines[0]}")
    for f in ("wall_s","proc_cpu_s","generation_light_s","centers_per_s","allocated_main_B_per_center","gc_count","gc_collection_ms","ready_p50_s","ready_p95_s","ready_p99_s"):
        a,b=[statistics.median(float(row[f]) for row in metrics[key]) for key in ("baseline",candidate)]
        print(f"{f}: baseline {a:.6g}; batch {b:.6g}"+(f"; baseline/batch {a/b:.4f}" if b else ""))
    for m in ("baseline",candidate):
        names=[n for mode,n in cases if mode==m]
        first=[float(re.search(r"(?m)^center -3_-1 ([0-9.]+)ms", (out/f"{n}.log").read_text())[1]) for n in names]
        print(f"{m}: first requested center median {statistics.median(first):.1f} ms")

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("out",type=pathlib.Path,help="new output directory on the intended filesystem")
    p.add_argument("--summary-only",action="store_true")
    p.add_argument("--candidate",choices=("batch","progressive","compact","anchor","anchor-reuse"),default="batch")
    p.add_argument("--classes",help="classpath with the benchmark, baseline classes, and resources")
    p.add_argument("--assets",type=pathlib.Path,help="directory containing surface.gz, carver.gz, features.gz, server-26.4.1.jar")
    p.add_argument("--java",default="java");p.add_argument("--cpu",type=int)
    a=p.parse_args();out=a.out.resolve()
    if a.summary_only:summarize(out,a.candidate);return
    if a.classes is None or a.assets is None or a.cpu is None:p.error("provide --classes, --assets and --cpu")
    out.mkdir(exist_ok=False,parents=True);assets=a.assets.resolve()
    print(subprocess.run([a.java,"-version"],capture_output=True,text=True,check=True).stderr)
    if shutil.which("findmnt"):
        print(subprocess.check_output(["findmnt","-T",str(out),"-o","SOURCE,FSTYPE,TARGET"],text=True))
    for name in ("surface.gz","carver.gz","features.gz","server-26.4.1.jar"):
        with (assets/name).open("rb") as fp:
            print(name,hashlib.file_digest(fp,"sha256").hexdigest())
    for mode,r in CASES:
        if mode=="batch":mode=a.candidate
        cmd=["taskset","-c",str(a.cpu),a.java,"-XX:-UsePerfData","-Xms1024m","-Xmx1024m",f"-Xlog:gc:file={out/(r+'-gc.log')}","-cp",a.classes,"calcite.world.OverworldRankPrefixBatchBench",mode,str(out/r),str(assets)]
        print("running",r,flush=True)
        with (out/f"{r}.log").open("x") as fp:subprocess.run(cmd,stdout=fp,stderr=subprocess.STDOUT,check=True)
    summarize(out,a.candidate)

if __name__=="__main__":main()
