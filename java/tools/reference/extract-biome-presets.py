#!/usr/bin/env python3
"""Get the two climate parameter lists from both independent original adapters."""
import argparse
import gzip
import hashlib
import json
from pathlib import Path
import struct
import subprocess
import sys

sys.dont_write_bytecode = True
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from score_oracle import UPSTREAM_SHA, exchange


def run(adapter, kind, upstream):
    data = {}
    with subprocess.Popen([str(adapter.resolve())],cwd=upstream,stdin=subprocess.PIPE,stdout=subprocess.PIPE) as p:
        hello, blobs = exchange(p,{"type":"hello","protocol":1})
        if hello.get("adapter")!=kind or hello.get("game_version")!="26.4.1" or hello["probes"].get("biomes")!=1 or blobs:
            raise ValueError("invalid biomes reference")
        for i,preset in enumerate(("minecraft:nether","minecraft:overworld"),1):
            request = {"type":"run","id":i,"probe":"biomes","case":"java-preset", "input":{
                "settings":preset,"cached":True,"seed":"0","ops":[["list"]],
                "source":{"type":"minecraft:multi_noise","preset":preset}}}
            result,blobs=exchange(p,request,[b""])
            if result.get("status")!="ok" or len(blobs)!=1:
                raise ValueError(result)
            raw,=blobs
            names=result["output"]["biomes"]
            count,=struct.unpack_from(">i",raw)
            point=struct.Struct(">13qi")
            if len(raw)!=4+point.size*count:
                raise ValueError("invalid reference list")
            data[preset]=[list(fields[:-1])+[names[fields[-1]]] for fields in point.iter_unpack(raw[4:])]
        bye,_=exchange(p,{"type":"bye"})
        if bye.get("type")!="bye" or p.wait(timeout=10):
            raise ValueError("adapter did not close")
    return data


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--upstream",type=Path,required=True)
    p.add_argument("--native",type=Path,required=True)
    p.add_argument("--receipt",type=Path,required=True)
    p.add_argument("--vanilla",type=Path,required=True)
    p.add_argument("--output",type=Path,required=True)
    a=p.parse_args()
    receipt=json.loads(a.receipt.read_text())
    expected=subprocess.check_output(["git","-C",a.upstream,"rev-parse","HEAD"],text=True).strip()
    if expected!=UPSTREAM_SHA or receipt.get("source_commit")!=UPSTREAM_SHA or not receipt.get("release") or \
            hashlib.sha256(a.native.read_bytes()).hexdigest()!=receipt.get("binary_sha256"):
        raise ValueError("incorrect native reference")
    original=run(a.native,"calcite",a.upstream)
    vanilla=run(a.vanilla,"vanilla",a.upstream)
    if original!=vanilla:
        raise ValueError("biome preset tables differ between original adapters")
    numbers={k:len(v) for k,v in original.items()}
    payload=json.dumps(original,sort_keys=True,separators=(',',':')).encode()
    with a.output.open('wb') as stream, gzip.GzipFile(filename='',mode='wb',fileobj=stream,mtime=0) as zipped:
        zipped.write(payload)
    print(f"Exact independent preset lists: {numbers}; SHA-256 {hashlib.sha256(payload).hexdigest()}")


if __name__=="__main__":
    main()
