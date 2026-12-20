#!/usr/bin/env python3
"""Export the stock note instrument tables from the pinned block facts."""
import hashlib
import re
import runpy
import struct
import sys
from pathlib import Path

helpers = runpy.run_path(str(Path(__file__).with_name("extract-feature-facts.py")))
source = Path(sys.argv[1]).read_bytes().replace(b"\r\n", b"\n")
if hashlib.sha256(source).hexdigest() != helpers["FACT"]:
    raise ValueError("unexpected block facts source")


def body(name):
    return source.decode().split(f"pub fn {name}()", 1)[1].split("\n}", 1)[0]


names = re.findall(r'"([a-z_]+)"', body("instrument_names"))
blocks = helpers["array"](body("block_instruments"), "instruments")
above = helpers["array"](body("instruments_above"), "instruments")
if not names or names[0] != "harp" or len(names) > 64 or not all(0 <= i < len(names) for i in blocks + above):
    raise ValueError("invalid note instrument table")

with Path(sys.argv[2]).open("wb") as out:
    out.write(struct.pack(">IIQ", 0x4e494631, len(blocks), sum(1 << i for i in set(above))))
    out.write(struct.pack(">H", len(names)))
    for label in names:
        name = label.encode("ascii")
        out.write(struct.pack(">H", len(name)))
        out.write(name)
    out.write(bytes(blocks))
