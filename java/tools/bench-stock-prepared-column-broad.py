#!/usr/bin/env python3
"""Native-checked reused-model material columns, ABBAAB, CPU-isolated."""
import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import statistics
import subprocess
import sys

p=argparse.ArgumentParser(description=__doc__)
p.add_argument("--native",type=Path,required=True)
p.add_argument("--adapter",type=Path,required=True)
p.add_argument("--classpath",required=True)
p.add_argument("--tools",type=Path,required=True)
p.add_argument("--work",type=Path,required=True)
p.add_argument("--cpu",type=int,default=8)
a=p.parse_args()
sys.dont_write_bytecode=True
sys.path.insert(0,str(a.tools))
import bench_oracle as bench
from bench_hot_paths import classpath_hash
# The exact previously certified signed column corpus supplies our cuts.
import importlib.util
spec=importlib.util.spec_from_file_location("column_proof",Path(__file__).with_name("verify-native-stock-column-prefix.py"))
proof=importlib.util.module_from_spec(spec)
spec.loader.exec_module(proof)


def require(v,msg):
    if not v:raise RuntimeError(msg)


def sha(b):return hashlib.sha256(b).hexdigest()


def p95(v):return sorted(v)[math.ceil(.95*len(v))-1]


require(os.sched_getaffinity(0)=={a.cpu},"pin driver and all children")
require(not any(os.environ.get(k) for k in ("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS")),"unexpected JVM properties")
require(subprocess.check_output(["git","-C",str(a.native),"rev-parse","HEAD"],text=True).strip()==proof.NATIVE_REV,"native revision")
require(sha(a.adapter.read_bytes())==proof.NATIVE_SHA,"native adapter identity")
require(subprocess.check_output(["git","-C",str(a.tools.parent.parent),"rev-parse","HEAD"],text=True).strip()=="80012a2f2414adc3d150f315c119185f11245480","base revision")
root_paths=[Path(p) for p in a.classpath.split(os.pathsep)]; cp_hash=classpath_hash(root_paths)
cases=[]
for row in proof.additional():
    level=tuple(row["input"]["level"])
    if level not in ((-64,384),(-64,192),(32,160),(128,192)):continue
    ops=row["input"]["ops"]
    if level!=(-64,384):
        # four signed local seams, two far edges and two random signed cuts.
        row["input"]["ops"]=[ops[j] for j in (0,5,10,15,16,17,30,31)]
    cases.append(row)
require(len(cases)==28 and sum(len(c["input"]["ops"]) for c in cases)==392,"unexpected cut inventory")
inputs=[]
frames=[]
for i,row in enumerate(cases,1):
    level=row["input"]["level"]
    for _,x,z in row["input"]["ops"]:
        inputs.append("\t".join(map(str,[row["input"]["seed"],x,z,*level]))+"\n")
    frames.append((i,bench.pack(row,"terrain",i)[0]))
payload="".join(inputs).encode()
with bench.adapter([str(a.adapter)],a.native) as (proc,hello,_):
    require(hello["probes"].get("terrain")==1,"terrain schema")
    parts=[]
    for i,frame in frames:
        result,blobs=bench.run_frame(proc,frame,i)
        require(result=={} and len(blobs)==1,"native material error")
        parts.extend(blobs)
expected=b"".join(parts)
a.work.mkdir(exist_ok=True,parents=True)
cuts=a.work/"material-cuts.tsv"
raw=a.work/"material-native.bin"
cuts.write_bytes(payload);raw.write_bytes(expected)
print(f"28 exact native cuts; 392 columns; {len(expected)} bytes sha {sha(expected)}; input {sha(payload)}",flush=True)
runs=[]
warm=[]
for i,v in enumerate("ABBAAB",1):
    cmd=["java","-ea","-Xms512m","-Xmx512m","-XX:+UseSerialGC","-XX:ActiveProcessorCount=1",
         "-Dcalcite.referenceRawTerrainRunPairs=true","-Dcalcite.referenceStockShallowMin=false",
         "-Dcalcite.referenceStockColumnSkyPrefix=true","-Dcalcite.referenceCompactEarlyDensity=false",
         "-Dcalcite.referencePreparedStockColumn="+("true" if v=="B" else "false"),
         "-cp",a.classpath,"calcite.world.StockColumnPrefixWarm",str(cuts),str(raw)]
    text=subprocess.check_output(cmd,text=True)
    (a.work/f"column-broad-{i}-{v}.log").write_text(text)
    vals=[]
    for line in text.splitlines():
        r=line.split("\t")
        if r[0]=="warm":
            warm.append(dict(fork=i,variant=v,batches=int(r[1]),wall_ns=int(r[2]),process_ns=int(r[3])))
        elif r[0]=="sample":
            vals.append(dict(fork=i,variant=v,sample=int(r[1]),wall_ns=int(r[2]),main_ns=int(r[3]),
                             process_ns=int(r[4]),allocated=int(r[5])))
    require(len(vals)==7,"incomplete measurements")
    runs.extend(vals)
    print(i,v,"p50 wall/main/process/alloc",*[statistics.median(t[k] for t in vals) for k in ("wall_ns","main_ns","process_ns","allocated")],flush=True)
summary={}
for v in "AB":
    rows=[r for r in runs if r["variant"]==v]
    summary[v]={k:{"p50":statistics.median(r[k] for r in rows),"p95":p95([r[k] for r in rows])}
                for k in ("wall_ns","main_ns","process_ns","allocated")}
report=dict(base="80012a2f2414adc3d150f315c119185f11245480",native=proof.NATIVE_REV,cpu=a.cpu,order="ABBAAB",writer=True,material_prefix=True,shallow=False,compact=False,prepared_column_property="calcite.referencePreparedStockColumn",
            warm_batches=30,measured_batches=7,columns_per_batch=392,exact_batches=6*39,exact_columns=6*39*392,
            native_frames=28,native_bytes=len(expected),native_sha256=sha(expected),input_sha256=sha(payload),
            warm=warm,runs=runs,summary=summary)
require(classpath_hash(root_paths)==cp_hash,"classpath changed")
require(subprocess.check_output(["git","-C",str(a.tools.parent.parent),"rev-parse","HEAD"],text=True).strip()==report["base"],"base changed")
report["classpath_sha256"]=cp_hash
report["native_binary_sha256"]=sha(a.adapter.read_bytes())
report["compiler"]="ff3db0faa92327a95489169732761d34c24ce9a7"
report["java_version"]=subprocess.check_output(["java","-version"],stderr=subprocess.STDOUT,text=True).strip()
(a.work/"broad-prepared-column-ab.json").write_text(json.dumps(report,indent=2)+"\n")
print(json.dumps(summary,indent=2))
