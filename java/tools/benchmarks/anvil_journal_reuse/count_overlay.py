#!/usr/bin/env python3
"""Create an isolated identical codec counter overlay, not a production source edit."""
import argparse
from pathlib import Path

p = argparse.ArgumentParser(description=__doc__)
p.add_argument("--source", type=Path, required=True)
p.add_argument("--out", type=Path, required=True)
args = p.parse_args()
text = args.source.read_text()
field = "    private final int id;"
branch = "        if (this == LZ4) return Lz4RegionBlocks.writeBlocks(raw);"
if text.count(field) != 1 or text.count(branch) != 1:
    raise ValueError("encoder source layout changed; inspect before instrumenting")
text = text.replace(field, "    static long benchDeflates;\n" + field)
text = text.replace(branch, branch + "\n        if(this==DEFLATE)benchDeflates++;")
path = args.out / "calcite/world/AnvilCompression.java"
path.parent.mkdir(parents=True, exist_ok=True)
with path.open("x") as out:
    out.write(text)
print(path)
