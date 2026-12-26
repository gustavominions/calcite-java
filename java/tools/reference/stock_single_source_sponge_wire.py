"""Pinned native one-source sponge registered absorb sound witness."""
import argparse
import pathlib
import re
import struct
import subprocess
import sys
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
from stock_sculk_amethyst_wire_reference import varint, f32, sound_seed

REVISION = "0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0"


def read(repo, path):
    return subprocess.check_output(["git", "-C", str(repo), "show", f"{REVISION}:{path}"], text=True)


def names(data, needle):
    return re.findall(r'"([^"]*)"', next(line for line in data.splitlines() if needle in line))


def reference(repo):
    builtin=read(repo,"src/registry/builtin.calx")
    packets=names(read(repo,"src/protocol/ids.calx"),'"bundle_delimiter", "add_entity"')
    sounds=names(builtin,'=> ["entity.allay.ambient_with_item"')
    sound=varint(packets.index("sound"))+varint(sounds.index("block.sponge.absorb")+1)+varint(4)
    sound+=struct.pack(">iiiffQ",36,52,36,1.,1.,sound_seed(1))
    print("S|"+sound.hex())



if __name__ == "__main__":
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument("native_checkout",type=pathlib.Path)
    reference(parser.parse_args().native_checkout)
