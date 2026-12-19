#!/usr/bin/env python3
"""Export the pinned Calcite block-state to POI mapping for live Java worlds."""
import hashlib
import re
import struct
import sys
from pathlib import Path

SOURCE_SHA = "9fe92b9319be1c30b3ab9f1ac1570c4397e1d607a7aa2df4004f2e679671de43"


def main():
    source = Path(sys.argv[1]).read_bytes().replace(b"\r\n", b"\n")
    if hashlib.sha256(source).hexdigest() != SOURCE_SHA:
        raise ValueError("unexpected block facts source")
    part = source.decode().split("pub fn poi_states()", 1)[1].split("\n}", 1)[0]
    values = list(map(int, re.findall(r"\d+", re.search(r"let pairs: List<u32> = \[(.*?)\]", part, re.S)[1])))
    states = [-1] * 37840
    for state, kind in zip(values[::2], values[1::2], strict=True):
        states[state] = kind
    Path(sys.argv[2]).write_bytes(struct.pack(">II", 0x504F4931, len(states)) + struct.pack(f">{len(states)}b", *states))


if __name__ == "__main__":
    main()
