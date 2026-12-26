"""Pinned native direct input class mapping and distance-13 calibrated berry wire witness."""
import argparse
import ast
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


def vector(data, name):
    text = data.split(f"pub fn {name}()", 1)[1]
    return ast.literal_eval(re.search(r" = (\[.*?\])", text, re.DOTALL).group(1))


def reference(repo):
    builtin=read(repo,"src/registry/builtin.calx")
    blocks=names(builtin,'5 => ["air", "stone"')
    facts=read(repo,"src/world/block_facts.calx")
    classes=vector(facts,"class_names")
    vectors=[vector(facts,name) for name in ("signal_classes","own_signal_classes","direct_signal_classes","signal_source_classes")]
    # These are the exact native generated method-owner class tables used
    # by signal_kinds_of/own_signal_kind and signal_tables.
    for name, expected in (("air",("BlockBehaviour",)*4),
                           ("target",("BlockBehaviour","TargetBlock","BlockBehaviour","TargetBlock")),
                           ("redstone_block",("BlockBehaviour","PoweredBlock","BlockBehaviour","PoweredBlock"))):
        actual=tuple(classes[vec[blocks.index(name)]] for vec in vectors)
        assert actual==expected, (name,actual)
    source=read(repo,"src/worldgen/facts.calx")
    assert '(os == "TargetBlock" or os == "DaylightDetectorBlock") and ds == "BlockBehaviour"' in source
    assert 'else if kind == SIGNAL_POWER {\n                w = power' in source
    assert 'else if kind == SIGNAL_BLOCK {\n                w = 15' in source
    packets=names(read(repo,"src/protocol/ids.calx"),'"bundle_delimiter", "add_entity"')
    particles=names(builtin,'10 => ["angry_villager"')
    sounds=names(builtin,'=> ["entity.allay.ambient_with_item"')
    pos=(14<<38)|(8<<12)|6
    particle=varint(packets.index("level_particles"))+varint(particles.index("vibration"))+varint(0)+struct.pack(">q",pos)+varint(13)+bytes(2)
    particle+=struct.pack(">dddffffff",1.5,6.5,8.5,*([0.]*6))+varint(1)+varint(0)
    pitch=f32(f32(.25*f32(.2))+f32(.8))
    sound=varint(packets.index("sound"))+varint(sounds.index("block.sculk_sensor.clicking")+1)+varint(4)
    sound+=struct.pack(">iiiffQ",116,52,68,1.,pitch,sound_seed(1))
    print("P|"+particle.hex());print("S|"+sound.hex())


if __name__ == "__main__":
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument("native_checkout",type=pathlib.Path)
    reference(parser.parse_args().native_checkout)
