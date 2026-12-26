"""Source-derived dry full-faced vein discharge witness."""
import argparse
import hashlib
import io
import json
import math
from pathlib import Path
import re
import zipfile
from stock_sealed_catalyst_reference import solids, arr, f32, OFFSETS, add

def source(src,bundle):
    solids(src)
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
    assert not {"minecraft:obsidian","minecraft:sculk"}&replace
    print("tag",len(replace),hashlib.sha256(("\n".join(sorted(replace))+"\n").encode()).hexdigest())
    reg=(src/"src/registry/builtin.calx").read_text()
    blocks=re.findall(r'"([^"]*)"',next(l for l in reg.splitlines() if '5 => ["air"' in l))
    text=(src/"src/world/blocks.calx").read_text();first=arr(text,"first_states")
    starts=arr(text,"property_starts");props=arr(text,"block_properties")
    def table(name):
        return json.loads(text.split("pub fn "+name+"()",1)[1].split("return ",1)[1].split("\n}",1)[0].strip())
    names=table("property_names");values=table("property_values");vein=blocks.index("sculk_vein")
    directions=["down","up","north","south","west","east"]
    for mask in range(1,64):
        offset=0
        for k in props[starts[vein]:starts[vein+1]]:
            wanted="false" if names[k]=="waterlogged" else "true" if (mask>>directions.index(names[k]))&1 else "false"
            offset=offset*len(values[k])+values[k].index(wanted)
        print("state",mask,first[vein]+offset)
    print("state",0,0)

def fixture():
    a=(8,6,8);b=(3,6,3);c=(3,6,11)
    candidates={add(a,(0,0,-1)),add(a,(1,0,0))}
    diag=add(a,(1,0,-1))
    serial=0
    def draw(n):
        nonlocal serial
        result=(serial*31+5)%n
        serial+=1
        print("draw",n,result);return result
    def charge_draws(charge):
        for i in range(6,1,-1):draw(i)
        print("draw",10,0)
        return charge//2
    print("turn",1)
    charge=charge_draws(20)
    shuffled=list(range(18))
    for i in range(18,1,-1):
        j=draw(i);shuffled[i-1],shuffled[j]=shuffled[j],shuffled[i-1]
    to=None
    for i in shuffled:
        p=add(a,OFFSETS[i])
        if p==diag:continue # both cardinal intermediary faces FULL
        if p in candidates:to=p
    assert to is not None
    print("row",*to,charge,1,1,0)
    print("event",*to,(int(math.log1p(charge)/f32(2.3))+1)*64)
    assert charge_draws(1)==0
    print("event",*b,0)
    assert charge_draws(1)==0
    print("event",*c,0)
    print("turn",2)
    print("row",*to,charge,0,1,0)
    print("event",*to,(int(math.log1p(charge)/f32(2.3))+1)*64)
    print("guard",3)
    print("row",*to,charge,0,1,0) # later open/partial geometry is deliberately refused by this bounded port

if __name__=="__main__":
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument("calx_checkout",type=Path);ap.add_argument("server_bundle",type=Path)
    args=ap.parse_args();source(args.calx_checkout,args.server_bundle);fixture()
