#!/usr/bin/env python3
"""Extract original native cursor source; run actual multiface on a closed dry fixture."""
from pathlib import Path
import hashlib

root = Path(__file__).resolve().parents[3]
native = (root / "src/world/sculk_spread.calx").read_text()
start = native.index("const GROWTH_SPAWN_COST:")
intro = native[start:native.index("\n\n/// `CatalystListener", start)]
start = native.index("pub fn update_cursors_with<")
body = native[start:native.index("fn push_up<", start)].rstrip()
start = native.index("fn on_discharged<")
tail = native[start:].rstrip()
source = "\n\n".join([intro, body, tail])
digest = hashlib.sha256(source.encode()).hexdigest()
if digest != "88e56879442206c1f8dd0e792e107d7803b4e304844aba2cb75003b1f9635cac":
    raise SystemExit("native cursor positive source changed: " + digest)
template = (root / "java/docs/evidence/stock_partial_vein_fixture.calx.in").read_text()
(root / "src/stock_partial_vein_fixture.calx").write_text(template.replace("@NATIVE_CURSOR_SOURCE@", source))
print("native cursor source SHA-256", digest)
