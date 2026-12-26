"""Pinned native turtle egg crack, onPlace particles and ordinary receiver wire witness."""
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
    particles=names(builtin,'10 => ["angry_villager"')
    sounds=names(builtin,'=> ["entity.allay.ambient_with_item"')
    pos=(8<<38)|(8<<12)|6
    particle=varint(packets.index("level_particles"))+varint(particles.index("vibration"))+varint(0)+struct.pack(">q",pos)+varint(5)+bytes(2)
    particle+=struct.pack(">dddffffff",4.5,6.5,4.5,*([0.]*6))+varint(1)+varint(0)
    pitch=f32(f32(.25*f32(.2))+f32(.8))
    sound=varint(packets.index("sound"))+varint(sounds.index("block.sculk_sensor.clicking")+1)+varint(4)
    sound+=struct.pack(">iiiffQ",68,52,68,1.,pitch,sound_seed(1))
    wet_sound=varint(packets.index("sound"))+varint(sounds.index("entity.turtle.egg_crack")+1)+varint(4)
    wet_sound+=struct.pack(">iiiffQ",36,52,36,f32(.7),f32(f32(.9)+f32(f32(.25)*f32(.2))),sound_seed(1))
    wet_click=sound[:-8]+struct.pack(">Q",sound_seed(2))
    boost=varint(packets.index("level_event"))+struct.pack(">iqi?",2012,(4<<38)|(4<<12)|6,15,False)
    print("B|"+boost.hex());print("W|"+wet_sound.hex());print("P|"+particle.hex());print("S|"+sound.hex());print("T|"+wet_click.hex())


if __name__ == "__main__":
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument("native_checkout",type=pathlib.Path)
    reference(parser.parse_args().native_checkout)
