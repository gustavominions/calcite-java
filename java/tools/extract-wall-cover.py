#!/usr/bin/env python3
"""Copy the pinned Calx wall coverage exceptions into a Java resource."""
import argparse
import gzip
import re
from pathlib import Path

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("upstream", type=Path)
parser.add_argument("output", type=Path)
args = parser.parse_args()
facts = (args.upstream / "src/world/block_facts.calx").read_text()
body = facts.split("pub fn wall_cover()", 1)[1].split("\n}", 1)[0]
pairs = list(map(int, re.findall(r"\d+", body.split(" = [", 1)[1].split("]", 1)[0])))
masks = bytearray(b"\xff" * 37840)
if len(pairs) % 2:
    raise ValueError("incomplete wall coverage pair")
for state, mask in zip(pairs[::2], pairs[1::2]):
    if not 0 <= state < len(masks) or not 0 <= mask <= 31 or masks[state] != 255:
        raise ValueError("invalid stock wall coverage exception")
    masks[state] = mask
with args.output.open("wb") as output, gzip.GzipFile(filename="", mode="wb", fileobj=output, mtime=0) as out:
    out.write(masks)
