"""Print the pinned stock dry copper trapdoor transformation rows from the server bundle."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import zipfile

def main():
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument("server_bundle",type=Path)
    ap.add_argument("calx_checkout",type=Path)
    args=ap.parse_args()
    builtin=(args.calx_checkout/"src/registry/builtin.calx").read_text()
    blocks=re.findall(r'"([^"]*)"',next(l for l in builtin.splitlines() if '5 => ["air"' in l))
    sounds=re.findall(r'"([^"]*)"',next(l for l in builtin.splitlines() if '=> ["entity.allay.ambient_with_item"' in l))
    with zipfile.ZipFile(args.server_bundle) as bundle:
        jar=next(n for n in bundle.namelist() if n.startswith("META-INF/versions/") and n.endswith(".jar"))
        with zipfile.ZipFile(io.BytesIO(bundle.read(jar))) as server:
            data=server.read("data/minecraft/block_transformer/axe.json")
    print("axe.json sha256",hashlib.sha256(data).hexdigest())
    rows=[]
    for t in json.loads(data):
        for r in t["block_state_provider"].get("rules",[]):
            a=r["if_true"].get("blocks")
            if not isinstance(a,str) or not a.endswith("copper_trapdoor"):
                continue
            assert r["if_true"]["type"]=="minecraft:matching_blocks"
            assert r["then"]["type"]=="minecraft:copy_properties"
            assert t["item_damage_per_use"]==1 and not t.get("disallowed_faces") and not t.get("loot_table")
            b=r["then"]["source"]["id"]
            rows.append((blocks.index(a[10:]),blocks.index(b[10:]),t["particle"],sounds.index(t["sound"][10:])))
    assert len(rows)==7
    for row in sorted(rows):
        print(*row)
    for i in range(1198,1202):
        assert blocks[i+4]=="waxed_"+blocks[i]
        print(i,i+4,"wax_on",sounds.index("item.honeycomb.wax_on"))

if __name__=="__main__":
    main()
