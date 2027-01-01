#!/usr/bin/env python3
"""Extract actual pinned native finite noise volume witnesses for cell rectangles."""
import argparse
import hashlib
import json
import math
from pathlib import Path
import subprocess
import sys
sys.dont_write_bytecode=True
from bench_oracle import adapter,digest,pack,run_frame

p=argparse.ArgumentParser(description=__doc__)
p.add_argument("--upstream",type=Path,required=True)
p.add_argument("--native",type=Path,required=True)
p.add_argument("--output",type=Path,required=True)
a=p.parse_args()
assert subprocess.check_output(["git","-C",str(a.upstream),"rev-parse","HEAD"],text=True).strip()=="0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0"
assert hashlib.sha256(a.native.read_bytes()).hexdigest()=="563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d"
cases=json.loads((a.upstream/"cases/noise/generated.json").read_text())["cases"]
golden=json.loads((a.upstream/"expected/26.4.1/noise.json").read_text())["hashes"]
selected=[]
controls={}
for c in cases:
    v=c["input"]
    if v["fn"]!="volume" or len(v["volume"])!=9:continue
    nx,ny,nz=v["volume"][:3]
    kind=v["noise"]["type"]
    if not (0<nx<=16 and 0<ny<=384 and 0<nz<=16 and nx*ny*nz<=65536):continue
    if not all(math.isfinite(float(v[k])) for k in ("xz_scale","y_scale","amplitude")):continue
    if kind in ("normal","perlin","legacy_nether") and nx<=5 and nz<=5 and ny<=49 and nx*nz>1:
        selected.append(c)
    elif ((kind in ("smeared","fbm") and (nx,ny,nz)==(5,49,5)) or
          (kind=="normal" and (nx,ny,nz)==(16,16,16))) and kind not in controls:
        controls[kind]=c
selected+=list(controls.values())
receipt=[]
with adapter([str(a.native.resolve())],a.upstream) as (proc,hello,_):
    assert hello["probes"]["noise"]==1
    for i,c in enumerate(selected,1):
        result,blobs=run_frame(proc,pack(c,"noise",i)[0],i)
        assert digest(result,blobs)==golden[c["id"]],("sealed mismatch",c["id"])
        # Invalid constructor fixtures are not an ordinary lattice owner.
        if result!={} or len(blobs)!=1:continue
        receipt.append(dict(id=c["id"],input=c["input"],bytes=len(blobs[0]),
                            sha256=hashlib.sha256(blobs[0]).hexdigest(),golden=digest(result,blobs)))
a.output.write_text(json.dumps(receipt,indent=2)+"\n")
print("actual native sealed volume frames",len(receipt),"f32",sum(r["bytes"]//4 for r in receipt))
