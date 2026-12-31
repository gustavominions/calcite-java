#!/usr/bin/env python3
"""Pinned actual PotentSulfur dry shape, onPlace and no-ticker branch."""
import hashlib, re, sys
from pathlib import Path
root, out=Path(sys.argv[1]),Path(sys.argv[2])
def source(path,digest):
    raw=(root/path).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=digest:
        raise ValueError("native revision changed: "+path)
    return raw.decode()
shapes=source("src/worldgen/shapes.calx","e08367f67d4dad924e072d30bb9cebc54717dd767e3d5af8b6b33f96bf92c2f5")
blocks=source("src/world/block_updates.calx","9967b259c0c26d1e6ecb0a696807ef0aa193049fbb35ca4f6be22071dde17a77")
ticks=source("src/world/block_entity_ticks.calx","061e80d099eede08a5438a55081cfd7bfb6ecea69e9737ed5ffd1d043b74901a")
be=source("src/worldgen/block_entities.calx","110fda15b1729c7f1647417a12f6782166c06decf09f5ab6cc6e78e90c840848")
level=source("src/server/level.calx","f1cd54a25c2978bafdefbcb638e5954f946d61ed2b3141df5188174f5cf8be26")
assert 'if kind == "minecraft:potent_sulfur" {\n        t.insert("countdown", Tag.Int(-1))' in be
assert "if same_kind {\n                if not same_ticker {\n                    self.update_ticker(f, k, pos, state)\n                }\n                return\n            }" in level
assert 'old_block != block or not f.has_block_entity(state)' in level
assert 'let ticker = self.block_entity_ticker(f, sky, kind, state)' in level and 'if ticker == NO_TICKER {\n            self.remove_binding(p)\n            return' in level
pieces={
    "DRY": re.search(r"(?ms)^pub fn potent_sulfur\b.*?^\}",shapes).group(),
    "SHAPE": re.search(r"(?ms)^    if kind == SHAPE_POTENT_SULFUR \{.*?^    \}",shapes).group(),
    "PLACE": re.search(r'(?ms)^    if kind == "PotentSulfurBlock" \{.*?^    \}',blocks).group(),
    "TICK": re.search(r'(?ms)^    if kind == "minecraft:potent_sulfur" \{.*?^    \}',ticks).group(),
}
template=Path(__file__).with_name("stock_dry_sulfur_fixture.calx.in").read_text()
for key,body in pieces.items():
    token="/* "+key+"_SOURCE */"
    assert template.count(token)==1
    template=template.replace(token,body)
out.write_text(template)
