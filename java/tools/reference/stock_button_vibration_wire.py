"""Print source-format button release / sensor arrival sound packet goldens."""
import argparse
import pathlib
import re
import struct
import subprocess
import sys
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
from stock_sculk_amethyst_wire_reference import varint, f32, sound_seed

REVISION = "0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0"


def fields(repo, path, needle):
    data = subprocess.check_output(["git", "-C", str(repo), "show", f"{REVISION}:{path}"], text=True)
    return re.findall(r'"([^"]*)"', next(line for line in data.splitlines() if needle in line))


def reference(repo):
    packet = fields(repo, "src/protocol/ids.calx", '"bundle_delimiter", "add_entity"').index("sound")
    ids = fields(repo, "src/registry/builtin.calx", '=> ["entity.allay.ambient_with_item"')
    for i, (key, x, y, z, pitch) in enumerate([
        ("block.wooden_button.click_off", 8, 6, 6, 1.),
        ("block.stone_button.click_off", 6, 6, 8, 1.),
        ("block.sculk_sensor.clicking", 8, 6, 8, f32(f32(.25 * f32(.2)) + f32(.8)))
    ], 1):
        body = varint(packet) + varint(ids.index(key) + 1) + varint(4)
        body += struct.pack(">iiiffQ", 8*x+4, 8*y+4, 8*z+4, 1., pitch, sound_seed(i))
        print(body.hex())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("native_checkout", type=pathlib.Path)
    reference(parser.parse_args().native_checkout)
