#!/usr/bin/env python3
"""Pinned native flat dry plain RailState placement and reciprocal topology."""
import hashlib, io, json, sys, zipfile
from pathlib import Path
root, out = Path(sys.argv[1]), Path(sys.argv[2])
def source(path,digest):
    raw=(root/path).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=digest:
        raise ValueError("native revision changed: "+path)
    return raw.decode()
rails=source("src/world/rails.calx","17c0359595d5ae6bb229782869dc9910e1b200b675cfe40a245191961305b850")
source("src/worldgen/signals.calx","02b1fcde5077ec7e0e7400334fd9acc99f0962b1705cf121282de489921f4ffe")
source("src/worldgen/survive.calx","d366c4e170c19a6eb5e9828f3953df8a140bd339198a2487ccff2a91152f65f8")
level=source("src/server/level.calx","f1cd54a25c2978bafdefbcb638e5954f946d61ed2b3141df5188174f5cf8be26")
assert "if now != state {\n            self.uncovered_since(x, y, z, old)\n            return true\n        }\n        let before = self.sent_total()\n        self.sent_block(pos, x, y, z, old, state, flags)" in level
if len(sys.argv)==4:
    with zipfile.ZipFile(sys.argv[3]) as outer:
        entry=next(n for n in outer.namelist() if n.startswith("META-INF/versions/") and n.endswith(".jar"))
        with zipfile.ZipFile(io.BytesIO(outer.read(entry))) as inner:
            tag=inner.read("data/minecraft/tags/block/rails.json")
    assert hashlib.sha256(tag).hexdigest()=="fa33f7e0ee5381b318e70b3a0a96a73ea420c75355ac77e9ae69933491585a99"
    assert json.loads(tag)["values"]==["minecraft:rail","minecraft:powered_rail","minecraft:detector_rail","minecraft:activator_rail"]
body=rails[rails.index("const NORTH_SOUTH"):rails.index("/// `DetectorRailBlock.onPlace`")]
template=Path(__file__).with_name("stock_plain_rail_fixture.calx.in").read_text()
assert template.count("/* RAIL_SOURCE */")==1
out.write_text(template.replace("/* RAIL_SOURCE */",body))
