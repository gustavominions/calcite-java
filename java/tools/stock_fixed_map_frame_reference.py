"""Native stock fixed-map frame pairing and passive tracker cadence fence."""
import argparse
import re
import struct
from pathlib import Path
from stock_fixed_frame_pair_reference import v

def main():
    ap=argparse.ArgumentParser(description=__doc__);ap.add_argument("calx_checkout",type=Path)
    src=ap.parse_args().calx_checkout
    reg=(src/"src/registry/builtin.calx").read_text().splitlines()
    def table(predicate):
        return re.findall(r'"([^"]*)"',next(l for l in reg if predicate(l)))
    entities=table(lambda l:'7 => ["acaci' in l)
    items=table(lambda l:'8 => ["air"' in l)
    components=table(lambda l:'"custom_data"' in l and '"map_id"' in l and '"max_stack_size"' in l)
    item_id=items.index("filled_map");component=components.index("map_id")
    ids=re.findall(r'"([^"]*)"',next(l for l in (src/"src/protocol/ids.calx").read_text().splitlines()
                                          if '"bundle_delimiter", "add_entity"' in l))
    print("map",item_id,component)
    for base in (100,102):
        for i,mid in enumerate((5,17)):
            eid=base+1+i;direction=5 if i==0 else 1
            type_id=entities.index("item_frame" if i==0 else "glow_item_frame")
            angles=(0,192) if i==0 else (-64,0)
            print("pair",base,i)
            print("packet",v(ids.index("bundle_delimiter")).hex())
            b=v(ids.index("add_entity"))+v(eid)+struct.pack(">qq",2026,500+i)+v(type_id)
            b+=struct.pack(">ddd",float(4+4*i),64.,4.)+bytes((0,angles[0]&255,angles[1]&255,0))+v(direction)
            print("packet",b.hex())
            fields=bytes((8,12,direction,9,7,1))+v(item_id)+bytes((1,0))+v(component)+v(mid)
            if i:fields+=bytes((10,1,3))
            print("packet",(v(ids.index("set_entity_data"))+v(eid)+fields+bytes((255,))).hex())
            print("packet",v(ids.index("bundle_delimiter")).hex())
    # Native initial needs_sync, then active tracker runs only. Preserve run
    # counter for held/listed pause and start again on physical reactivation.
    runs=0;started=False
    for i in range(32):
        if i==31:runs=0;started=False
        listed=i not in (18,19,20)
        active=6<=i<=17 or 21<=i<=30
        due=listed and (not started or active) and runs%10==0
        print("turn",i,int(listed),int(active),int(due))
        if listed and (not started or active):runs+=1;started=True

if __name__=="__main__":main()
