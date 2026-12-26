"""Native stock cauldron drip level-event packet format, at fixture position (6,6,8)."""
import argparse
import pathlib
import re
import struct
import subprocess

REVISION = "0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0"


def reference(repo):
    proto = subprocess.check_output(["git", "-C", str(repo), "show", f"{REVISION}:src/protocol/ids.calx"], text=True)
    ids = re.findall(r'"([^"]*)"', next(line for line in proto.splitlines() if '"bundle_delimiter", "add_entity"' in line))
    assert ids.index("level_event") < 128
    # Native source cauldron_drip emits 1047 water, 1046 lava, data0, local.
    pos = (6 << 38) | (8 << 12) | 6
    for event in (1047, 1046, 1047, 1047):
        body = bytes([ids.index("level_event")]) + struct.pack(">iQi?", event, pos, 0, False)
        print(f"W|{event}|{body.hex()}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("native_checkout", type=pathlib.Path)
    reference(parser.parse_args().native_checkout)
