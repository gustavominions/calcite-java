#!/usr/bin/env python3
"""Pinned native plain-shape dispatch for the checked stock material scope."""
import hashlib, re, sys
from pathlib import Path
root, out=Path(sys.argv[1]),Path(sys.argv[2])
def source(path,digest):
    raw=(root/path).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=digest:
        raise ValueError("native revision changed: "+path)
    return raw.decode()
facts=source("src/worldgen/facts.calx","793c342a77d3de6efb7cac105940708d49793ba060add56a04b4cd08bdb356ec")
shapes=source("src/worldgen/shapes.calx","e08367f67d4dad924e072d30bb9cebc54717dd767e3d5af8b6b33f96bf92c2f5")
level=source("src/server/level.calx","f1cd54a25c2978bafdefbcb638e5954f946d61ed2b3141df5188174f5cf8be26")
assert 'plain_shapes.push(class == plain_class)' in facts
assert 'names[ci] == "BlockBehaviour"' in facts
assert 'not f.is_plain_shape(nb)' in level
guard=re.search(r'(?ms)^    let block = e.facts.block\(state\)\n    if e.facts.is_plain_shape\(block\) \{.*?^    \}',shapes).group()
material=(Path(__file__).parents[2]/"src/main/java/calcite/world/StockPlainShapeMaterials.java").read_text()
names=re.search(r'(?ms)MATERIAL_NAMES="""\s*(.*?)\s*"""',material).group(1).split()
assert len(names)==192 and len(set(names))==192
template=Path(__file__).with_name("stock_plain_shape_materials_fixture.calx.in").read_text()
out.write_text(template.replace("/* ACTUAL_GUARD */",guard).replace("/* MATERIALS */",",".join('"'+n+'"' for n in names)))
