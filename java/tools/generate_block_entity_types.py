#!/usr/bin/env python3
"""Export block-entity types for stock blocks."""
import hashlib
import json
import re
import struct
import sys
from pathlib import Path

SOURCE_SHA = "9fe92b9319be1c30b3ab9f1ac1570c4397e1d607a7aa2df4004f2e679671de43"


def main():
    raw = Path(sys.argv[1]).read_bytes().replace(b"\r\n", b"\n")
    if hashlib.sha256(raw).hexdigest() != SOURCE_SHA:
        raise ValueError("unexpected block facts")
    source = raw.decode()
    names = [json.loads(s) for s in re.findall(r'"[^"]+"',
             source.split("pub fn block_entity_names()", 1)[1].split("\n}", 1)[0])]
    part = source.split("pub fn block_entity_blocks()", 1)[1].split("\n}", 1)[0]
    pairs = list(map(int, re.findall(r"\d+", re.search(r"let pairs: List<u32> = \[(.*?)\]", part, re.S)[1])))
    with Path(sys.argv[2]).open("wb") as out:
        out.write(struct.pack(">II", 0x42455431, len(pairs) // 2))
        for block, kind in zip(pairs[::2], pairs[1::2], strict=True):
            name = names[kind].encode("ascii")
            out.write(struct.pack(">IH", block, len(name)) + name)


if __name__ == "__main__":
    main()
