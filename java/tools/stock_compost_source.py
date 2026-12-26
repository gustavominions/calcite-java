"""Verify pinned ordinary stock compostable context-int source providers."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import zipfile

def main():
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument("server_bundle",type=Path)
    args=ap.parse_args()
    with zipfile.ZipFile(args.server_bundle) as bundle:
        jar=next(n for n in bundle.namelist() if n.startswith("META-INF/versions/") and n.endswith(".jar"))
        with zipfile.ZipFile(io.BytesIO(bundle.read(jar))) as server:
            for name in ("always_add_one","low","low_medium","medium","medium_high"):
                data=server.read("data/minecraft/context_int_provider/compostable/"+name+".json")
                d=json.loads(data)
                if name=="always_add_one":
                    assert d==1
                    weight=100
                else:
                    assert d["type"]=="minecraft:number_dispatcher"
                    assert d["cases"]==[{"condition":{"type":"minecraft:match_block","blocks":"minecraft:composter","state":{"level":"0"}},"value":1}]
                    dist=d["default"]
                    assert dist["type"]=="minecraft:weighted_list" and len(dist["distribution"])==2
                    a,b=dist["distribution"]
                    assert a["data"]==1 and b["data"]==0 and a["weight"]+b["weight"]==100
                    weight=a["weight"]
                print(f"minecraft:compostable/{name}\t{weight}\t{hashlib.sha256(data).hexdigest()}")
if __name__=="__main__":
    main()
