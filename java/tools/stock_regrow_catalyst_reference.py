"""Source-derived isolated six-faced dry regrow and charge witness."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import zipfile
import math
from stock_sealed_catalyst_reference import solids, arr, f32

def tag(bundle):
    def resolve(z,name,seen=()):
        if name in seen:raise ValueError(name)
        obj=json.loads(z.read("data/minecraft/tags/block/"+name+".json"))
        out=set()
        for value in obj["values"]:
            key=value if isinstance(value,str) else value["id"]
            if key.startswith("#minecraft:"):out.update(resolve(z,key[11:],seen+(name,)))
            else:out.add(key)
        return out
    with zipfile.ZipFile(bundle) as outer:
        jar=next(n for n in outer.namelist() if n.startswith("META-INF/versions/") and n.endswith(".jar"))
        with zipfile.ZipFile(io.BytesIO(outer.read(jar))) as inner:
            result=resolve(inner,"sculk_replaceable")
    assert "minecraft:obsidian" not in result and "minecraft:stone" in result
    print("tag",len(result),hashlib.sha256(("\n".join(sorted(result))+"\n").encode()).hexdigest())

def full_vein(src):
    builtin=(src/"src/registry/builtin.calx").read_text()
    blocks=re.findall(r'"([^"]*)"',next(l for l in builtin.splitlines() if '5 => ["air"' in l))
    sounds=re.findall(r'"([^"]*)"',next(l for l in builtin.splitlines() if '=> ["entity.allay.ambient_with_item"' in l))
    text=(src/"src/world/blocks.calx").read_text()
    def table(name):
        return json.loads(text.split("pub fn "+name+"()",1)[1].split("return ",1)[1].split("\n}",1)[0].strip())
    first=arr(text,"first_states");starts=arr(text,"property_starts");props=arr(text,"block_properties")
    names=table("property_names");values=table("property_values")
    vein=blocks.index("sculk_vein");offset=0
    for k in props[starts[vein]:starts[vein+1]]:
        want="false" if names[k]=="waterlogged" else "true"
        offset=offset*len(values[k])+values[k].index(want)
    print("vein",vein,first[vein]+offset)
    print("sound_id",sounds.index("block.sculk.spread"))

def turns():
    # Source order: expired -> regrow -> existing full vein discharge -> delayed merge.
    r=(8,6,8);other=(12,6,8);dead=(2,6,8)
    serial=0
    def perm_draw(b):
        nonlocal serial
        print("draw",b,(serial*17+3)%b)
        serial+=1
    def draws(n):
        for b in range(6,1,-1):perm_draw(b)
        print("draw",10,0)
        if n>0:
            for b in range(18,1,-1):perm_draw(b)
    charge=9
    for age in range(1,8):
        print("turn",age)
        if age==1:
            print("event",*dead,0)
            print("sound",*r)
            charge=int(f32(charge*.5))
            draws(charge)
            draws(0);print("event",*other,0)
            charge+=3
        elif age&1:
            charge=int(f32(charge*.5));draws(charge)
        if charge>0:
            print("row",*r,charge,age&1,1,63)
            print("event",*r,(int(math.log1p(charge)/f32(2.3))+1)*64+63)
        else:print("event",*r,0)

if __name__=="__main__":
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument("calx_checkout",type=Path)
    ap.add_argument("server_bundle",type=Path)
    args=ap.parse_args()
    solids(args.calx_checkout)
    tag(args.server_bundle)
    full_vein(args.calx_checkout)
    turns()
