#!/usr/bin/env python3
"""Six isolated long-warm exact 48-chunk batches, changing only the optional vector-run property."""
import argparse
import json
import math
import os
from pathlib import Path
import statistics
import subprocess

p=argparse.ArgumentParser(description=__doc__)
p.add_argument("--classpath",required=True,help="includes compiled NativeCaveVolumeLongWarm")
p.add_argument("--work",required=True,type=Path)
a=p.parse_args()
if os.sched_getaffinity(0)!={7}:raise RuntimeError("pin driver and child JVMs to CPU7, matching harness diagnostics")
if any(os.environ.get(k) for k in ("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS")):raise RuntimeError("unexpected JVM properties")
a.work.mkdir(exist_ok=True,parents=True)
SHA="c428c3945547b4a4f24f169e777632940d9da227b242d6f8aa3d6f264eb1d37e"
def require(ok,what):
    if not ok:raise RuntimeError(what)
def fields(s):
    return {k:(v if k=="sha256" else int(v)) for k,v in (t.split("=",1) for t in s.split())}
runs=[];warm=[]
for i,v in enumerate("ABBAAB",1):
    text=subprocess.check_output(["java","--add-modules","jdk.incubator.vector","-ea","-Xms500m","-Xmx500m","-XX:+UseSerialGC","-XX:ActiveProcessorCount=1",
        "-Dcalcite.tileBenchWarmups=30","-Dcalcite.referenceRawTerrainRunPairs=true","-Dcalcite.referenceStockColumnSkyPrefix=true",
        "-Dcalcite.referencePreparedStockColumn=false","-Dcalcite.referenceCompactEarlyDensity=false",
        "-Dcalcite.referenceStockShallowMin=false","-Dcalcite.countNativeCellRectangles=false",
        "-Dcalcite.referenceNativeCellRectangles=false","-Dcalcite.countNativeNoiseVectors=false",
        "-Dcalcite.referenceNativeNoiseVectors="+("true" if v=="B" else "false"),
        "-cp",a.classpath,"calcite.world.NativeCaveVolumeLongWarm","bench"],text=True)
    (a.work/f"broad-{i}-{v}.log").write_text(text)
    samples=[];diag=None;warms=0
    for line in text.splitlines():
        if line.startswith("warmup_batches="):
            r=fields(line);require(r["warmup_batches"]==30,"wrong warmup")
            warm.append(dict(fork=i,variant=v,**r));warms+=1
        elif line.startswith("diag "):
            diag=fields(line[5:])
        elif line.startswith("elapsed_ns="):
            r=fields(line);require(r["sha256"]==SHA and diag is not None,"exact hash or diagnostics absent")
            samples.append(dict(fork=i,variant=v,batch=len(samples),**r,**diag));diag=None
    require(len(samples)==3 and warms==1,"incomplete measurements")
    runs.extend(samples)
    print(i,v,"p50 wall/main/process/allocated",*[statistics.median(t[k] for t in samples) for k in ("elapsed_ns","cpu_ns","process_ns","allocated_bytes")],flush=True)
summary={}
for v in "AB":
    rows=[r for r in runs if r["variant"]==v]
    summary[v]={k:{"p50":statistics.median(r[k] for r in rows),"p95":sorted(r[k] for r in rows)[math.ceil(.95*len(rows))-1]}
                for k in ("elapsed_ns","cpu_ns","process_ns","allocated_bytes")}
report=dict(base="2ef49a7c61461939e2e25f1bb54894f6a25eba93",module="jdk.incubator.vector",rectangle=False,cpu=7,order="ABBAAB",warmup_batches=30,measured_batches=3,
    chunks_per_batch=48,verified_batches=198,verified_chunks=9504,full_sha256=SHA,writer=True,column_prefix=True,prepared_column=False,compact=False,shallow=False,counts=False,
    warm=warm,runs=runs,summary=summary)
(a.work/"vector-noise-broad-ab.json").write_text(json.dumps(report,indent=2)+"\n")
print(json.dumps(summary,indent=2))
