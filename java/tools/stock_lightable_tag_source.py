"""Verify the pinned stock virtual lightable block tags from the official server bundle."""
import argparse, hashlib, io, json, zipfile
from pathlib import Path

def main():
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument("server_bundle",type=Path);args=ap.parse_args()
    with zipfile.ZipFile(args.server_bundle) as bundle:
        jar=next(n for n in bundle.namelist() if n.startswith("META-INF/versions/") and n.endswith(".jar"))
        with zipfile.ZipFile(io.BytesIO(bundle.read(jar))) as server:
            for name,count in (("candles",17),("candle_cakes",17),("campfires",2)):
                data=server.read("data/minecraft/tags/block/"+name+".json")
                values=json.loads(data)["values"]
                assert len(values)==count and len(set(values))==count and all(isinstance(n,str) and n.startswith("minecraft:") for n in values)
                print(name+"\t"+hashlib.sha256(data).hexdigest()+"\t"+",".join(values))
if __name__=="__main__":main()
