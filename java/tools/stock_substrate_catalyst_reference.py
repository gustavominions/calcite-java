"""Source-derived ordinary isolated full-faced vein substrate conversion."""
import argparse
import io
import json
import math
from pathlib import Path
import struct
import zipfile
from stock_discharge_catalyst_reference import source
from stock_sealed_catalyst_reference import f32, OFFSETS, add, packed
from stock_sculk_amethyst_wire_reference import fields,varint,sound_seed

DIRECTIONS=[(0,-1,0),(0,1,0),(0,0,-1),(0,0,1),(-1,0,0),(1,0,0)]
CENTERS=[(3,6,3),(8,6,3),(13,6,3),(3,6,10),(8,6,10),(13,6,10)]
CHARGES=[1,20,1,100,1,1000]

def reference(src,bundle):
    source(src,bundle)
    # Facts.collision_full_block, bit 8 in generated state_facts.
    facts=packed((src/"src/world/block_facts.calx").read_text(),"state_facts")
    assert facts[1]&8 and facts[33076]&8 and facts[4925]&8
    with zipfile.ZipFile(bundle) as outer:
        jar=next(n for n in outer.namelist() if n.startswith("META-INF/versions/") and n.endswith(".jar"))
        def tag(z,name,seen=()):
            if name in seen:raise ValueError(name)
            result=set()
            for v in json.loads(z.read("data/minecraft/tags/block/"+name+".json"))["values"]:
                key=v if isinstance(v,str) else v["id"]
                result.update(tag(z,key[11:],seen+(name,)) if key.startswith("#minecraft:") else [key])
            return result
        with zipfile.ZipFile(io.BytesIO(outer.read(jar))) as inner:
            replace=tag(inner,"sculk_replaceable")
    assert "minecraft:stone" in replace and not {"minecraft:obsidian","minecraft:sculk"}&replace
    print("substrate",len(replace))
    names=fields(src/"src/registry/builtin.calx", '=> ["entity.allay.ambient_with_item"')
    packets=fields(src/"src/protocol/ids.calx", '"bundle_delimiter", "add_entity"')
    snd_id=names.index("block.sculk.spread")+1
    def sound(n,p):
        x,y,z=p;body=varint(packets.index("sound"))+varint(snd_id)+varint(4)
        body+=struct.pack(">iiiffQ",x*8+4,y*8+4,z*8+4,1.,1.,sound_seed(n))
        print("sound",*p,body.hex())
    def event(p,data):
        x,y,z=p;packed=((x&0x3ffffff)<<38)|((z&0x3ffffff)<<12)|(y&0xfff)
        body=varint(packets.index("level_event"))+struct.pack(">iQi?",3006,packed,data,False)
        print("event",*p,data,body.hex())
    serial=0
    def draw(n):
        nonlocal serial
        val=(serial*31+5)%n;serial+=1
        print("draw",n,val);return val
    print("turn",1)
    for i,(center,d,charge) in enumerate(zip(CENTERS,DIRECTIONS,CHARGES,strict=True)):
        target=add(center,d);origin=add(center,(0,6,0));newmask=63&~(1<<i)
        print("case",i,*origin,*center,*target,charge,newmask)
        for n in range(6,1,-1):draw(n)
        # Only one full-collision support in sculk_replaceable: no push-up;
        # no spreadable face and no other vein beside the converted block.
        sound(i+1,target)
        charge-=1
        if charge==0:
            event(center,0);continue
        order=list(range(18))
        for n in range(18,1,-1):
            j=draw(n);order[n-1],order[j]=order[j],order[n-1]
        assert d in OFFSETS and sum(p==d for p in OFFSETS)==1
        print("row",i,*target,charge,1,1,0)
        event(target,(int(math.log1p(charge)/f32(2.3))+1)*64)
    print("turn",2)
    for i,(center,d,charge) in enumerate(zip(CENTERS,DIRECTIONS,CHARGES,strict=True)):
        if charge==1:continue
        target=add(center,d);charge-=1
        print("row",i,*target,charge,0,1,0)
        event(target,(int(math.log1p(charge)/f32(2.3))+1)*64)

if __name__=="__main__":
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument("calx_checkout",type=Path);ap.add_argument("server_bundle",type=Path)
    args=ap.parse_args();reference(args.calx_checkout,args.server_bundle)
