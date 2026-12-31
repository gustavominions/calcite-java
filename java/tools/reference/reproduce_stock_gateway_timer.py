#!/usr/bin/env python3
"""Extract the exact native held gateway timer and event source into a local trace adapter."""
from pathlib import Path
import hashlib
import re

root = Path(__file__).resolve().parents[3]
ticker = (root / "src/world/block_entity_ticks.calx").read_text()
level = (root / "src/server/level.calx").read_text()

def fn(name):
    start = re.search(r"^(?:pub )?fn " + name + r"(?:<|\()", ticker, re.M)
    if not start:
        raise SystemExit("missing native " + name)
    end = ticker.index("\n}", start.end()) + 2
    return ticker[start.start():end]

start = ticker.index("pub const GATEWAY_COOLDOWN:")
constants = ticker[start:ticker.index("\n\n", start)]
functions = "\n\n".join(fn(n) for n in ["gateway_tick", "trigger_cooldown", "tags_at"])
start = level.index('        if entity == "minecraft:end_gateway" {')
event = level[start:level.index("\n        }", start) + 10]
digest = hashlib.sha256((constants + "\n\n" + functions + "\n\n" + event).encode()).hexdigest()
if digest != "35e508b4218a971766251ac7f07129a209786bf5eb6509a07fd8469f233a90d5":
    raise SystemExit("native held gateway source changed: " + digest)
source = (root / "java/docs/evidence/stock_gateway_timer_fixture.calx.in").read_text()
source = source.replace("@NATIVE_GATEWAY_CONSTANTS@", constants).replace("@NATIVE_GATEWAY_FUNCTIONS@", functions)
source = source.replace("@NATIVE_GATEWAY_EVENT@", event)
(root / "src/stock_gateway_timer_fixture.calx").write_text(source)
print("native passive gateway source SHA-256", digest)
