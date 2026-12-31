#!/usr/bin/env python3
"""Pinned native shelf onPlace/side-chain source in an empty held line."""
import hashlib, io, json, sys, zipfile
from pathlib import Path
root, out = Path(sys.argv[1]), Path(sys.argv[2])
def source(path, digest):
    raw=(root/path).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=digest:
        raise ValueError("native revision changed: "+path)
    return raw.decode()
shelves=source("src/world/shelves.calx","f787e5d50f2f820b7c03a1c29e13af581f4e2ae2a23625db0a9f485bafcf5ba7")
entities=source("src/worldgen/block_entities.calx","110fda15b1729c7f1647417a12f6782166c06decf09f5ab6cc6e78e90c840848")
level=source("src/server/level.calx","f1cd54a25c2978bafdefbcb638e5954f946d61ed2b3141df5188174f5cf8be26")
assert 'if kind == "minecraft:shelf" {\n        t.insert("Items", Tag.List([]))\n        t.insert("align_items_to_bottom", Tag.Byte(0))' in entities
assert "if now != state {\n            self.uncovered_since(x, y, z, old)\n            return true\n        }\n        let before = self.sent_total()\n        self.sent_block(pos, x, y, z, old, state, flags)" in level
# Optional same pinned official server bundle used by the physical test.
if len(sys.argv)==4:
    with zipfile.ZipFile(sys.argv[3]) as outer:
        entry=next(n for n in outer.namelist() if n.startswith("META-INF/versions/") and n.endswith(".jar"))
        with zipfile.ZipFile(io.BytesIO(outer.read(entry))) as inner:
            tag=inner.read("data/minecraft/tags/block/wooden_shelves.json")
    assert hashlib.sha256(tag).hexdigest()=="a9934fc780d5e6e533443a842f36eab0c09e14c19ff06d537d77964952f5b91c"
    tag_names=json.loads(tag)["values"]
    assert tag_names==["minecraft:"+w+"_shelf" for w in (
        "acacia","bamboo","birch","cherry","crimson","dark_oak","jungle","mangrove",
        "oak","pale_oak","spruce","warped","poplar")]
start=shelves.index("const UNCONNECTED")
stop=shelves.index('/// `ShelfBlock.neighborChanged`')
body=shelves[start:stop]
template=Path(__file__).with_name("stock_shelf_chain_fixture.calx.in").read_text()
assert template.count("/* SHELF_SOURCE */")==1
out.write_text(template.replace("/* SHELF_SOURCE */",body))
