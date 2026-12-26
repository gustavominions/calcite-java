"""Extract the authentic 26.4.1 walls tag used by native FenceGateBlock placement."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import sys
import zipfile

def main():
    a=argparse.ArgumentParser(description=__doc__)
    a.add_argument("server_bundle",type=Path)
    args=a.parse_args()
    with zipfile.ZipFile(args.server_bundle) as bundle:
        jar=next(n for n in bundle.namelist() if n.startswith("META-INF/versions/") and n.endswith(".jar"))
        with zipfile.ZipFile(io.BytesIO(bundle.read(jar))) as server:
            data=server.read("data/minecraft/tags/block/walls.json")
    rows=json.loads(data)["values"]
    assert len(rows)==37 and len(set(rows))==37 and all(v.startswith("minecraft:") for v in rows)
    print("source SHA256",hashlib.sha256(data).hexdigest(),file=sys.stderr)
    for value in rows: print(value)

if __name__=="__main__":
    main()
