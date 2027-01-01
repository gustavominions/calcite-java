#!/usr/bin/env python3
"""Untimed, exact native adapter verification for the opt-in stock shallow min proof."""
import argparse, hashlib, json, subprocess, sys
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import bench_oracle as bench

p=argparse.ArgumentParser()
p.add_argument("native",type=Path)
p.add_argument("adapter",type=Path)
p.add_argument("classpath")
p.add_argument("assets",type=Path)
a=p.parse_args()
native=a.native.resolve()
binary=a.adapter.resolve()
assert subprocess.check_output(["git","-C",str(native),"rev-parse","HEAD"],text=True).strip()=="0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0"
with binary.open("rb") as f:
    assert hashlib.file_digest(f,"sha256").hexdigest()=="563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d"
source=json.loads((native/"cases/terrain/generated.json").read_text())["cases"]
golden=json.loads((native/"expected/26.4.1/terrain.json").read_text())["hashes"]
assert len(source)==len(golden)==83
commands=[str(binary)],["java","-ea","-Xmx512m","-Dcalcite.referenceStockShallowMin=true","-cp",a.classpath,
                         "calcite.oracle.Main","--surface-assets",str(a.assets/"surface.json.gz"),
                         "--carver-assets",str(a.assets/"carvers.json.gz")]
total=allbytes=0
with bench.adapter(commands[0],native) as (calx,hello,_):
    with bench.adapter(commands[1],native) as (java,hello2,_):
        assert hello["probes"]["terrain"]==hello2["probes"]["terrain"]==1
        for i,case in enumerate(source,1):
            frame=bench.pack(case,"terrain",i)[0]
            expected=bench.run_frame(calx,frame,i)
            actual=bench.run_frame(java,frame,i)
            assert bench.digest(*expected)==golden[case["id"]],("native sealed differs",case["id"])
            assert actual==expected,("candidate raw bytes or metadata differ",case["id"])
            total+=1
            allbytes+=sum(map(len,expected[1]))
assert total==83
print(f"{total}/83 actual native terrain frames exact, {allbytes} binary blob bytes, every original sealed hash verified")
