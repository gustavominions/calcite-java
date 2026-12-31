#!/usr/bin/env python3
"""Exact pinned scaffolding shape, placement and supported scheduled body."""
import hashlib, re, sys
from pathlib import Path
root, out = Path(sys.argv[1]), Path(sys.argv[2])
def source(path, digest):
    raw = (root/path).read_bytes()
    if hashlib.sha256(raw).hexdigest() != digest:
        raise ValueError("native revision changed: "+path)
    return raw.decode()
blocks = source("src/world/block_updates.calx", "9967b259c0c26d1e6ecb0a696807ef0aa193049fbb35ca4f6be22071dde17a77")
shapes = source("src/worldgen/shapes.calx", "e08367f67d4dad924e072d30bb9cebc54717dd767e3d5af8b6b33f96bf92c2f5")
source("src/worldgen/survive.calx", "d366c4e170c19a6eb5e9828f3953df8a140bd339198a2487ccff2a91152f65f8")
scaffold = re.findall(r'(?ms)^    if kind == "ScaffoldingBlock" \{.*?^    \}', blocks)
assert len(scaffold) == 2
shape = re.search(r'(?ms)^    if kind == SHAPE_CREAKING_HEART or kind == SHAPE_SCAFFOLDING \{.*?^    \}', shapes).group()
water = re.search(r'(?ms)^fn tick_water\b.*?^\}', shapes).group()
template = Path(__file__).with_name("stock_scaffolding_support_fixture.calx.in").read_text()
for key,body in (("PLACEMENT",scaffold[0]),("TICK",scaffold[1]),("SHAPE",shape),("WATER",water)):
    token = "/* "+key+"_SOURCE */"
    assert template.count(token) == 1
    template=template.replace(token, body)
out.write_text(template)
