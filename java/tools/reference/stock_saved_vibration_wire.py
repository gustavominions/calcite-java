"""Emit pinned native-format packet goldens for the saved stock sculk fixtures.

Layout: src/server/level.calx send_vibration, src/server/network.calx level particle
publication, src/world/sources.calx sculk_activate; registry and packet IDs below.
Sound seeds are the fixture's existing Java publication sequence, not level RNG.
"""
import argparse
import re
import struct
import subprocess
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from stock_sculk_amethyst_wire_reference import varint, f32, sound_seed

REVISION = "0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0"


def fields(repo, path, needle):
    data = subprocess.check_output(["git", "-C", str(repo), "show", f"{REVISION}:{path}"], text=True)
    return re.findall(r'"([^"]*)"', next(line for line in data.splitlines() if needle in line))


def reference(repo):
    packets = fields(repo, "src/protocol/ids.calx", '"bundle_delimiter", "add_entity"')
    particles = fields(repo, "src/registry/builtin.calx", '10 => ["angry_villager"')
    sounds = fields(repo, "src/registry/builtin.calx", '=> ["entity.allay.ambient_with_item"')
    pos = (8 << 38) | (8 << 12) | 6
    for x, ticks in [(5.5, 3), (6.5, 2), (7.5, 1), (-7.5, 16)]:
        body = varint(packets.index("level_particles")) + varint(particles.index("vibration"))
        body += varint(0) + struct.pack(">q", pos) + varint(ticks) + bytes(2)
        body += struct.pack(">dddffffff", x, 6.5, 8.5, *([0.] * 6)) + varint(1) + varint(0)
        print(x, ticks, body.hex())
    # Native powered door event on its upper half: same floor delay, exact different source y.
    body = varint(packets.index("level_particles")) + varint(particles.index("vibration"))
    body += varint(0) + struct.pack(">q", pos) + varint(2) + bytes(2)
    body += struct.pack(">dddffffff", 6.5, 7.5, 8.5, *([0.] * 6)) + varint(1) + varint(0)
    print("upper_door", body.hex())
    for i, (key, draw) in enumerate([("block.sculk_sensor.clicking", .25), ("block.sculk_sensor.clicking_stop", .75)], 1):
        pitch = f32(f32(draw * f32(.2)) + f32(.8))
        body = varint(packets.index("sound")) + varint(sounds.index(key) + 1) + varint(4)
        body += struct.pack(">iiiffQ", 68, 52, 68, 1., pitch, sound_seed(i))
        print(key, body.hex())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("calx_checkout", type=Path)
    reference(parser.parse_args().calx_checkout)
