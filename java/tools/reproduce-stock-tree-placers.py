#!/usr/bin/env python3
"""Emit stock and skipped-upwards-branch receipts with the pinned native features adapter."""
import argparse, hashlib, json, sys
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parent))
from bench_oracle import adapter,pack,run_frame

def inputs():
    ground={"feature":{"type":"minecraft:fill_layer","height":0,"state":"minecraft:grass_block"},"placement":[]}
    start={"type":"minecraft:offset","x":8,"y":1,"z":8}
    # Unusually long upward offsets can skip the entire branch walk. The native
    # height cursor starts at current+branch_pos and still emits its two leaves.
    upwards={"type":"minecraft:tree","trunk_placer":{"type":"minecraft:upwards_branching_trunk_placer",
        "base_height":3,"height_rand_a":0,"height_rand_b":0,"extra_branch_steps":1,"extra_branch_length":
        {"type":"minecraft:uniform","min_inclusive":0,"max_inclusive":12},"place_branch_per_log_probability":1,
        "can_grow_through":["minecraft:air"]},"trunk_provider":{"id":"minecraft:oak_log"},
        "foliage_placer":{"type":"minecraft:blob_foliage_placer","height":1,"radius":2,"offset":0},
        "foliage_provider":{"id":"minecraft:oak_leaves"},"below_trunk_provider":{"id":"minecraft:dirt"},
        "minimum_size":{"type":"minecraft:two_layers_feature_size"},"decorators":[]}
    names=["oak","fancy_oak","acacia","mega_jungle_tree","dark_oak","azalea_tree","mangrove",
        "cherry","red_poplar","jungle_bush","pine","spruce","mega_pine","jungle_tree_no_vine","mega_spruce","skipped_upwards"]
    for name in names:
        feature=upwards if name=="skipped_upwards" else "minecraft:"+name
        trees=[ground,{"feature":feature,"placement":[start]}]
        entry={"feature":{"type":"minecraft:sequence","features":trees},"placement":[]}
        for seed in ([0,1,2,3,5,13,42,73] if name=="skipped_upwards" else [2,42]):
            yield name+"/"+str(seed),{"seed":"1837523","settings":"minecraft:end","level":[320,64],
                "source":{"type":"minecraft:fixed","biome":"minecraft:the_void"},"feature":entry,
                "ops":[["place",0,0,0,320,0,str(seed)]]}

def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument("native",type=Path);p.add_argument("source",type=Path)
    p.add_argument("output",type=Path);p.add_argument("--raw-dir",type=Path);a=p.parse_args()
    assert hashlib.sha256(a.native.read_bytes()).hexdigest()=="563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d", "unexpected rig"
    assert hashlib.sha256((a.source/"src/worldgen/trees.calx").read_bytes()).hexdigest()=="cf93e99af0972efd4fb40b98991d839dad8411b5e1795a53f1fe1b145858a99e", "unexpected trees source"
    if a.raw_dir:a.raw_dir.mkdir(exist_ok=True,parents=True)
    with adapter([str(a.native.resolve())],a.source.resolve()) as (proc,hello,_),a.output.open("w") as out:
        assert hello["probes"]["features"]==10
        for i,(name,frame) in enumerate(inputs(),1):
            packet,_=pack({"id":name,"input":frame},"features",i)
            result,blobs=run_frame(proc,packet,i)
            if result!={} or len(blobs)!=1:raise ValueError((name,result))
            body=blobs[0]
            if a.raw_dir:(a.raw_dir/(name.replace("/","-")+".bin")).write_bytes(body)
            out.write(json.dumps(dict(id=name,input=frame,size=len(body),sha=hashlib.sha256(body).hexdigest()),separators=(",",":"))+"\n")
            out.flush()
if __name__=="__main__":main()
