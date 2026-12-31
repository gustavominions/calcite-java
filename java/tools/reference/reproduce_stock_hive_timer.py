#!/usr/bin/env python3
"""Extract the exact native held-occupant positive source into a trace-only adapter."""
from pathlib import Path
import hashlib
import re

root = Path(__file__).resolve().parents[3]
level = (root / "src/server/level.calx").read_text()
ticker = (root / "src/world/block_entity_ticks.calx").read_text()

def method(name):
    start = re.search(r"^    fn " + name + r"\(", level, re.M)
    if not start:
        raise SystemExit("missing native " + name)
    end = level.index("\n    }", start.end()) + 6
    return level[start.start():end]

stay = method("each_bee_stays")
advance = method("tick_bees_inside")
start = ticker.index("fn hive_buzzes<")
buzz = ticker[start:ticker.index("\n}", start) + 2]
start = ticker.index('        if level.block_entity_list_len(x, y, z, "bees") == 0 {')
prefix = ticker[start:ticker.index("        let tags = tags_at", start)].rstrip()
digest = hashlib.sha256("\n\n".join([stay, advance, buzz, prefix]).encode()).hexdigest()
if digest != "4d955fa28b4537efed60ed2974830383f7ce49d68669deb417e8cdef51ae82ff":
    raise SystemExit("native hive positive source changed: " + digest)
source = (root / "java/docs/evidence/stock_hive_timer_fixture.calx.in").read_text()
source = source.replace("@NATIVE_HIVE_METHODS@", stay + "\n" + advance)
source = source.replace("@NATIVE_HIVE_BUZZ@", buzz).replace("@NATIVE_HIVE_TICKER_PREFIX@", prefix)
(root / "src/stock_hive_timer_fixture.calx").write_text(source)
print("native hive positive source SHA-256", digest)
