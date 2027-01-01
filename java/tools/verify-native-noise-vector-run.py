#!/usr/bin/env python3
"""Untimed complete native terrain proof for the separate JDK 21 vector provider."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys

sys.dont_write_bytecode=True
from bench_oracle import adapter,digest,pack,run_frame

p=argparse.ArgumentParser(description=__doc__)
p.add_argument("--upstream",type=Path,required=True)
p.add_argument("--native",type=Path,required=True)
p.add_argument("--classpath",required=True,help="includes core, optional provider and normal resources")
p.add_argument("--surface-assets",type=Path,required=True)
p.add_argument("--carver-assets",type=Path,required=True)
a=p.parse_args()
assert subprocess.check_output(["git","-C",str(a.upstream),"rev-parse","HEAD"],text=True).strip()=="0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0"
assert hashlib.sha256(a.native.read_bytes()).hexdigest()=="563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d"
source=json.loads((a.upstream/"cases/terrain/generated.json").read_text())["cases"]
golden=json.loads((a.upstream/"expected/26.4.1/terrain.json").read_text())["hashes"]
command=["java","-ea","-Xmx512m","--add-modules","jdk.incubator.vector",
         "-Dcalcite.referenceNativeNoiseVectors=true","-Dcalcite.referenceNativeCellRectangles=false",
         "-Dcalcite.referencePreparedStockColumn=false","-Dcalcite.referenceCompactEarlyDensity=false",
         "-Dcalcite.referenceStockShallowMin=false","-cp",a.classpath,"calcite.oracle.Main",
         "--surface-assets",str(a.surface_assets.resolve()),"--carver-assets",str(a.carver_assets.resolve())]
with adapter([str(a.native.resolve())],a.upstream) as (native,hn,_):
    with adapter(command,a.upstream) as (java,hj,_):
        assert hn["probes"]["terrain"]==hj["probes"]["terrain"]==1
        total=0;allbytes=0
        for i,c in enumerate(source,1):
            frame=pack(c,"terrain",i)[0]
            expect=run_frame(native,frame,i)
            assert digest(*expect)==golden[c["id"]],("native sealed differs",c["id"])
            assert run_frame(java,frame,i)==expect,("candidate differs",c["id"])
            total+=1;allbytes+=sum(map(len,expect[1]))
assert total==83 and allbytes==1105852
print(f"{total}/83 actual native terrain frames exact, {allbytes} binary blob bytes, every original sealed hash verified")
