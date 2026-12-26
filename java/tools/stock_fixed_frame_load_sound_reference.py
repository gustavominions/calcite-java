"""Independent native source-format sound bodies for supported saved frames."""
import argparse
import struct
from pathlib import Path
from stock_sculk_amethyst_wire_reference import fields, varint, sound_seed

def reference(src):
    names=fields(src/"src/registry/builtin.calx", '=> ["entity.allay.ambient_with_item"')
    packet=fields(src/"src/protocol/ids.calx", '"bundle_delimiter", "add_entity"').index("sound")
    # Native load_onto temporarily reattaches at floor(Pos), still SOUTH.
    # read_entity plays its existing sound before the next sidecar row.
    # Silent/empty and unsupported rows do not consume a supported sound receipt.
    # A normal honey-slide publication in the same level takes seed 4.
    for i, (entity, glow, x, y, z) in enumerate([
        (101,False,2,64,2), (104,True,12,68,5), (105,True,-15,63,-12),
        (106,False,2,64,2), (109,True,12,68,5), (110,True,-15,63,-12),
    ],1):
        at=(x+.5,y+.5,z+.03125)
        name="entity."+("glow_item_frame" if glow else "item_frame")+".add_item"
        body=varint(packet)+varint(names.index(name)+1)+varint(6)
        body+=struct.pack(">iiiffQ",*(int(v*8) for v in at),1.,1.,sound_seed(i if i<=3 else i+1))
        print(entity,*at,body.hex())

if __name__=="__main__":
    ap=argparse.ArgumentParser(description=__doc__);ap.add_argument("calx_checkout",type=Path)
    reference(ap.parse_args().calx_checkout)
