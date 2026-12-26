"""Verify the pinned vanilla ordinary candles tag from the supplied server bundle."""
import argparse, hashlib, io, json, zipfile
from pathlib import Path

def main():
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument("server_bundle",type=Path);args=ap.parse_args()
    with zipfile.ZipFile(args.server_bundle) as bundle:
        jar=next(n for n in bundle.namelist() if n.startswith("META-INF/versions/") and n.endswith(".jar"))
        with zipfile.ZipFile(io.BytesIO(bundle.read(jar))) as server:
            data=server.read("data/minecraft/tags/item/candles.json")
            d=json.loads(data);values=d["values"]
            assert len(values)==17 and len(set(values))==17 and all(isinstance(n,str) and n.startswith("minecraft:") for n in values)
            print("# sha256\t"+hashlib.sha256(data).hexdigest())
            print("\n".join(values))
if __name__=="__main__":main()
