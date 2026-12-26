"""Native stock dripstone level event 1504 from the pinned protocol table."""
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
    for length, d in ((1, 1), (1, 10), (1, 3), (2, 2), (5, 5), (11, 9)):
        pos = (6 << 38) | (8 << 12) | (4+d)
        body = bytes([ids.index("level_event")]) + struct.pack(">iQi?", 1504, pos, 0, False)
        print(f"W|{length}|{d}|{body.hex()}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("native_checkout", type=pathlib.Path)
    reference(parser.parse_args().native_checkout)
