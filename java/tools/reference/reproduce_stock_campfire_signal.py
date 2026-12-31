#!/usr/bin/env python3
"""Pinned campfire shape and same-kind ticker hint retirement source witness."""
import hashlib, re, sys
from pathlib import Path
root, out = Path(sys.argv[1]), Path(sys.argv[2])
def source(path, digest):
    raw=(root/path).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=digest:
        raise ValueError("native revision changed: "+path)
    return raw.decode()
shapes=source("src/worldgen/shapes.calx","e08367f67d4dad924e072d30bb9cebc54717dd767e3d5af8b6b33f96bf92c2f5")
level=source("src/server/level.calx","f1cd54a25c2978bafdefbcb638e5954f946d61ed2b3141df5188174f5cf8be26")
shape=re.search(r"(?ms)^    if kind == SHAPE_CAMPFIRE \{.*?^    \}",shapes).group()
ticker=re.search(r"(?ms)^    fn update_ticker\b.*?^    \}",level).group()
retire=re.search(r'(?ms)^        if kind == "minecraft:campfire" \{.*?^        \}',ticker).group()
make=re.search(r"(?ms)^    fn make_block_entity\b.*?^    \}",level).group()
assert 'if kind != "minecraft:campfire"' in make
assert "if same_kind {\n                if not same_ticker {\n                    self.update_ticker(f, k, pos, state)\n                }\n                return\n            }" in make
assert 'old_block != block or not f.has_block_entity(state)' in level
template=Path(__file__).with_name("stock_campfire_signal_fixture.calx.in").read_text()
for key,body in (("SHAPE",shape),("HINT",retire)):
    token="/* "+key+"_SOURCE */"
    assert template.count(token)==1
    template=template.replace(token,body)
out.write_text(template)
