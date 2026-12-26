"""Print the nine golden packet bodies for the held sculk/amethyst owner fixtures."""
import argparse
from pathlib import Path
import re
import struct

MASK = (1 << 64) - 1

def varint(n):
    out = bytearray()
    while n >= 128:
        out.append((n & 127) | 128)
        n >>= 7
    return bytes(out + bytes([n]))

def f32(x):
    return struct.unpack(">f", struct.pack(">f", x))[0]

def sound_seed(n):
    z = n * 0x9e3779b97f4a7c15 & MASK
    z = ((z ^ (z >> 30)) * 0xbf58476d1ce4e5b9) & MASK
    z = ((z ^ (z >> 27)) * 0x94d049bb133111eb) & MASK
    return z ^ (z >> 31)

def fields(path, needle):
    line = next(line for line in path.read_text().splitlines() if needle in line)
    return re.findall(r'"([^"]*)"', line)

def reference(src):
    ids = fields(src / "src/registry/builtin.calx", '=> ["entity.allay.ambient_with_item"')
    packet = fields(src / "src/protocol/ids.calx", '"bundle_delimiter", "add_entity"').index("sound")
    crystals = [(4,5,3),(11,5,3),(4,5,7),(11,5,7),(4,5,11),(11,5,11),(4,5,3)]
    for key, coords, draws, mul, add in [
        ("block.amethyst_block.chime", crystals, [0,.25,.5,.75,1-2**-24,.125,.375],1.2,.5),
        ("block.sculk_sensor.clicking_stop", [(7,9,8),(2,5,2)], [.25,.75],.2,.8),
    ]:
        for n, ((x,y,z), draw) in enumerate(zip(coords,draws,strict=True),1):
            pitch = f32(f32(draw * f32(mul)) + f32(add))
            body = varint(packet) + varint(ids.index(key)+1) + varint(4)
            body += struct.pack(">iiiffQ",8*x+4,8*y+4,8*z+4,1.,pitch,sound_seed(n))
            print(key,body.hex())

if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("calx_checkout",type=Path)
    reference(ap.parse_args().calx_checkout)
