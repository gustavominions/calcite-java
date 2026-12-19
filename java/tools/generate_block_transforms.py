#!/usr/bin/env python3
"""Export the pinned stock block-state rotation and mirror deltas."""
import hashlib
import runpy
import struct
import sys
from pathlib import Path

helpers = runpy.run_path(str(Path(__file__).with_name("extract-feature-facts.py")))
source = Path(sys.argv[1]).read_bytes().replace(b"\r\n", b"\n")
if hashlib.sha256(source).hexdigest() != helpers["FACT"]:
    raise ValueError("unexpected block facts source")
tables = [helpers["table"](source.decode(), name) for name in
          ("state_turns", "state_mirrors_left_right", "state_mirrors_front_back")]
with Path(sys.argv[2]).open("wb") as out:
    out.write(struct.pack(">II", 0x42544631, helpers["COUNT"]))
    for table in tables:
        out.write(struct.pack(f">{len(table)}H", *(value & 0xffff for value in table)))
