#!/usr/bin/env python3
"""Exact pinned native two-frame A/B, changing only prepared stock column property."""
import argparse,hashlib,json,math,os,statistics,struct,subprocess,sys,time
from pathlib import Path
p=argparse.ArgumentParser()
p.add_argument("--native",required=True,type=Path)
p.add_argument("--adapter",required=True,type=Path)
p.add_argument("--classpath",required=True)
p.add_argument("--assets",required=True,type=Path)
p.add_argument("--tools",required=True,type=Path)
p.add_argument("--report",required=True,type=Path)
p.add_argument("--cpu",type=int,default=8)
a=p.parse_args()
sys.path.insert(0,str(a.tools))
import bench_oracle as bench
from bench_hot_paths import classpath_hash
def require(ok,msg):
    if not ok:raise RuntimeError(msg)
def sha(p):
    with p.open("rb") as f:return hashlib.file_digest(f,"sha256").hexdigest()
def cpu(pid):
    fields=Path(f"/proc/{pid}/stat").read_text().rsplit(")",1)[1].split()
    return (int(fields[11])+int(fields[12]))/os.sysconf("SC_CLK_TCK")
def p95(vals):return sorted(vals)[math.ceil(.95*len(vals))-1]
require(os.sched_getaffinity(0)=={a.cpu},"pin driver and all children")
require(not any(os.environ.get(k) for k in ("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS")),"unexpected JVM properties")
require(subprocess.check_output(["git","-C",str(a.native),"rev-parse","HEAD"],text=True).strip()=="0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0","native revision")
require(sha(a.adapter)=="563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d","native adapter identity")
require(subprocess.check_output(["git","-C",str(a.tools.parent.parent),"rev-parse","HEAD"],text=True).strip()=="80012a2f2414adc3d150f315c119185f11245480","base revision")
require(sha(a.assets/"surface.json.gz")=="3b1e7dd617ecdbdc98d708afaa17fe57fc1de03fef321c8f1018d3543027f65b","surface asset")
require(sha(a.assets/"carvers.json.gz")=="8f9bb1d5b39ffc1355b2072b5733c6209e0d1666cb61928a0b7a3eb6369b5c8e","carver asset")
root_paths=[Path(p) for p in a.classpath.split(os.pathsep)]
cp_hash=classpath_hash(root_paths)
case={v["id"]:v for v in json.loads((a.native/"cases/terrain/generated.json").read_text())["cases"]}
golden=json.loads((a.native/"expected/26.4.1/terrain.json").read_text())["hashes"]
keys=["amplified-origin","overworld-origin"]
frames=[(i,k,bench.pack(case[k],"terrain",i)[0]) for i,k in enumerate(keys,1)]
input_raw=b"".join(v[2] for v in frames)
require(len(input_raw)==747 and hashlib.sha256(input_raw).hexdigest()=="cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321","wrong inputs")
def sweep(proc):return [bench.run_frame(proc,frame,i) for i,_,frame in frames]
def check_hello(hello):require(hello["probes"].get("terrain")==1,"terrain schema")
with bench.adapter([str(a.adapter)],a.native) as (proc,hello,_):
    check_hello(hello);expected=sweep(proc)
for (_,k,_),r in zip(frames,expected):
    require(bench.digest(*r)==golden[k],"native golden "+k)
output=b"".join(blob for row in expected for blob in row[1])
require(len(output)==56976 and hashlib.sha256(output).hexdigest()=="746e934a740881f5a2b3a75c57cfcb940b33595bc42f725e207cd0885634b78e","native output")
def exact(proc):
    rows=sweep(proc)
    require(rows==expected,"actual native frame metadata or bytes differ")
def command(v):
    return ["java","-Xms512m","-Xmx512m","-Dcalcite.referenceRawTerrainRunPairs=true","-Dcalcite.referenceStockShallowMin=false",
            "-Dcalcite.referenceStockColumnSkyPrefix=true","-Dcalcite.referenceCompactEarlyDensity=false",
            "-Dcalcite.referencePreparedStockColumn="+("true" if v=="B" else "false"),
            "-cp",a.classpath,"calcite.oracle.Main","--surface-assets",str(a.assets/"surface.json.gz"),"--carver-assets",str(a.assets/"carvers.json.gz")]
for v in "AB":
    with bench.adapter(command(v),a.native) as (proc,hello,_):
        check_hello(hello);exact(proc)
    print(v,"two exact native preflight frames",flush=True)
runs=[]
for i,v in enumerate("ABBAAB",1):
    with bench.adapter(command(v),a.native) as (proc,hello,_):
        check_hello(hello);exact(proc)
        for _ in range(150):exact(proc)
        values=[];c0=cpu(proc.pid)
        for _ in range(60):
            start=time.perf_counter_ns()
            rows=sweep(proc)
            values.append(time.perf_counter_ns()-start)
            require(rows==expected,"measured native frame differs")
        avg_cpu=(cpu(proc.pid)-c0)*1e3/60
        exact(proc)
        row={"fork":i,"variant":v,"round_ns":values,"p50_ns":statistics.median(values),
             "p95_ns":p95(values),"process_cpu_ms_per_sweep":avg_cpu}
        runs.append(row)
        print(f"{i} {v}: p50 {row['p50_ns']/1e6:.3f}, p95 {row['p95_ns']/1e6:.3f}, process CPU {avg_cpu:.3f} ms, 424 exact frames",flush=True)
summary={}
for v in "AB":
    group=[r for r in runs if r["variant"]==v]
    rows=[x for r in group for x in r["round_ns"]]
    summary[v]={"pooled_p50_ms":statistics.median(rows)/1e6,"pooled_p95_ms":p95(rows)/1e6,
                "median_fork_mean_process_cpu_ms":statistics.median(r["process_cpu_ms_per_sweep"] for r in group)}
report={"native":"0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0","base":"80012a2f2414adc3d150f315c119185f11245480","writer":True,"material_prefix":True,"shallow":False,"compact":False,"prepared_column_property":"calcite.referencePreparedStockColumn","cpu":a.cpu,"order":"ABBAAB","warm":150,"measured":60,
        "exact_frames":len(runs)*424,"preflight_frames":6,"input_sha256":hashlib.sha256(input_raw).hexdigest(),
        "output_sha256":hashlib.sha256(output).hexdigest(),"output_bytes":len(output),"runs":runs,"summary":summary}
require(classpath_hash(root_paths)==cp_hash,"classpath changed")
require(subprocess.check_output(["git","-C",str(a.tools.parent.parent),"rev-parse","HEAD"],text=True).strip()==report["base"],"base changed")
report["classpath_sha256"]=cp_hash
report["asset_sha256"]={k:sha(a.assets/k) for k in ("surface.json.gz","carvers.json.gz")}
report["native_binary_sha256"]=sha(a.adapter)
report["compiler"]="ff3db0faa92327a95489169732761d34c24ce9a7"
report["java_version"]=subprocess.check_output(["java","-version"],stderr=subprocess.STDOUT,text=True).strip()
a.report.write_text(json.dumps(report,indent=2)+"\n")
print(json.dumps(summary,indent=2))
