#!/usr/bin/env python3
"""Generate the selected pure stock material-density cases and native rig hashes."""
import argparse
import gzip
import hashlib
import json
from pathlib import Path
import shlex
import sys
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import bench_oracle as b

def node(kind, **fields):
    return {"type":"minecraft:"+kind, **fields}
def noise(name):
    return node("noise", noise="minecraft:"+name, xz_scale=.4, y_scale=.3)
def scaled(root):
    return node("clamp", input=node("add", left=.45, right=node("mul", left=.4, right=root)), min=.08, max=.92)
def blended(scale, factor):
    return node("old_blended_noise",xz_scale=.25,y_scale=scale,xz_factor=80.,y_factor=factor,smear_scale_multiplier=8.)
def case(label, root, seed=42, preset="overworld", points=((-3,5),), low=-32, richness=.75, gap=-1, export="old"):
    biome="nether_wastes" if preset=="nether" else "plains"
    rule=node("sequence",sequence=[
        node("ore_vein", density=scaled(root), richness=richness, filler_gap=gap,
             ore_block={"id":"minecraft:iron_ore"}, raw_ore_block={"id":"minecraft:raw_iron_block"},
             filler_block={"id":"minecraft:tuff"}, raw_ore_chance=.2),
        node("block",result_state={"id":"minecraft:stone"}),
    ])
    return {"id":label,"export":export,"input":{
        "seed":str(seed),"settings":"minecraft:"+preset,"level":[low,16],
        "source":node("fixed",biome="minecraft:"+biome),
        "ops":[["surface",x,z] for x,z in points],"rule":rule}}

def cases(asset):
    outputs=[
        case("legacy-temperature-modern",noise("nether/temperature"),points=((-3,5),(0,0))),
        case("legacy-vegetation-legacy",noise("nether/vegetation"),seed=-19,preset="nether",low=16,points=((-3,5),(1,-2))),
        case("legacy-richness-gap",.8,seed=98,richness=scaled(noise("nether/temperature")),gap=noise("nether/vegetation"),points=((-3,5),(4,-7))),
        case("legacy-gap-richness",.8,seed=-47,preset="nether",low=16,richness=scaled(noise("nether/vegetation")),gap=noise("nether/temperature")),
        case("inline-old-blended-modern",blended(.125,160),seed=42,points=((0,0),(-3,5))),
        case("inline-old-blended-legacy",blended(.375,60),seed=42,preset="nether",low=16),
        case("inline-outer-end-islands",node("end_outer_islands"),seed=42,points=((0,0),(-75,75))),
    ]
    defs=json.loads(gzip.open(asset,"rb").read())[5]
    for name in defs:
        points=((0,0),(-75,75)) if name in ("minecraft:end/islands","minecraft:end/sloped_cheese") else ((-3,5),)
        outputs.append(case(name,name,points=points,export="pure"))
    return outputs

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--upstream",type=Path,required=True)
    p.add_argument("--native",required=True)
    p.add_argument("--pure-assets",type=Path,required=True)
    p.add_argument("--out",type=Path,required=True)
    args=p.parse_args()
    rows=cases(args.pure_assets)
    args.out.mkdir(parents=True,exist_ok=True)
    hashes=[]
    with b.adapter(shlex.split(args.native),args.upstream.resolve()) as (proc,hello,_):
        for i,c in enumerate(rows,1):
            frame,_=b.pack(c,"surface",i)
            out,blobs=b.run_frame(proc,frame,i)
            if len(blobs)!=1:
                raise RuntimeError(f"{c['id']}: native failure {out}")
            payload=blobs[0]
            hashes.append([c["id"],len(payload),hashlib.sha256(payload).hexdigest()])
            print(*hashes[-1],flush=True)
    (args.out/"cases.json").write_text("[\n"+",\n".join(json.dumps(row,separators=(",",":")) for row in rows)+"\n]\n")
    (args.out/"hashes.tsv").write_text("".join("\t".join(map(str,h))+"\n" for h in hashes))
    print(f"{len(rows)} native frames, {sum(r[1] for r in hashes)} payload bytes")
if __name__=="__main__":
    main()
