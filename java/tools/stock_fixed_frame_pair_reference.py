"""Independent Calx source-format native stock fixed frame pairings."""
import argparse
import re
import struct
from pathlib import Path

def v(n):
    out=bytearray()
    while n>=128:out.append((n&127)|128);n>>=7
    return bytes(out+bytes([n]))

def source(src):
    reg=(src/"src/registry/builtin.calx").read_text().splitlines()
    def read(needle):
        return re.findall(r'"([^"]*)"',next(l for l in reg if needle in l))
    entities=read('7 => ["acaci')
    items=read('8 => ["air"')
    ids=re.findall(r'"([^"]*)"',next(l for l in (src/"src/protocol/ids.calx").read_text().splitlines()
                                          if '"bundle_delimiter", "add_entity"' in l))
    print("entity_types",entities.index("item_frame"),entities.index("glow_item_frame"))
    print("apple",items.index("apple"))
    return ids,entities,items

def fixtures(ids,entities,items):
    flags=[32,64,0,0,32,64]
    rotations=[2,0,5,0,1,7]
    angles=[(64,0),(-64,0),(0,128),(0,0),(0,64),(0,192)]
    for base in (100,106):
        for i in range(6):
            eid=base+1+i
            x=2+(i%3)*4;y=64;z=2+(i//3)*4
            type_id=entities.index("glow_item_frame" if i%2 else "item_frame")
            pitch,yaw=angles[i]
            print("pair",base,i)
            print("packet",v(ids.index("bundle_delimiter")).hex())
            # Tracker.add_entity_at_with: at the anchor, zero lp_vec3,
            # body pitch/yaw, zero head yaw, direction as the spawn data.
            spawn=v(ids.index("add_entity"))+v(eid)+struct.pack(">qq",2026,100+i)+v(type_id)
            spawn+=struct.pack(">ddd",float(x),float(y),float(z))+bytes((0,pitch&255,yaw&255,0))+v(i)
            print("packet",spawn.hex())
            fields=bytearray()
            if flags[i]:fields.extend((0,0,flags[i]))
            if i==4:fields.extend((3,8,1))
            if i==1:fields.extend((4,8,1,5,8,1))
            if i!=3:fields.extend((8,12,i))
            if i in (0,2,4):fields.extend(bytes((9,7,1))+v(items.index("apple"))+bytes((0,0)))
            if rotations[i]:fields.extend((10,1,rotations[i]))
            if fields:print("packet",(v(ids.index("set_entity_data"))+v(eid)+fields+bytes((255,))).hex())
            print("packet",v(ids.index("bundle_delimiter")).hex())

if __name__=="__main__":
    ap=argparse.ArgumentParser(description=__doc__);ap.add_argument("calx_checkout",type=Path)
    fixtures(*source(ap.parse_args().calx_checkout))
