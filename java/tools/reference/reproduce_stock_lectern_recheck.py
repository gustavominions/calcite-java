#!/usr/bin/env python3
"""Extract the actual ordinary native comparator receiver, notification and tick functions."""
from pathlib import Path
import hashlib
import re

root = Path(__file__).resolve().parents[3]
updates = (root / "src/world/block_updates.calx").read_text()
level = (root / "src/world/block_level.calx").read_text()

def fn(source, name):
    start = re.search(r"^(?:pub )?fn " + name + r"(?:<|\()", source, re.M)
    if not start:
        raise SystemExit("missing native " + name)
    return source[start.start():source.index("\n}", start.end()) + 2]

functions = "\n\n".join(fn(updates, name) for name in [
    "diode_locked", "diode_input", "diode_delay", "diode_check", "diode_prioritized",
    "comparator_check", "comparator_refresh", "unpack_comparator_input", "comparator_signal",
    "comparator_on", "comparator_input", "comparator_sides", "update_in_front", "update_in_front_with_notice"])
notify = "\n\n".join(fn(level, name) for name in ["update_output_signal", "update_output_signal_with_notice"])
start = updates.index("    if nk == NEIGH_DIODE {")
prefix = updates[start:updates.index("        let be =", start)].rstrip()
digest = hashlib.sha256("\n\n".join([functions, notify, prefix]).encode()).hexdigest()
if digest != "e535098a88eb85dcdcd494f74da885f60066946709e71bc887c51cb142e00311":
    raise SystemExit("native comparator source changed: " + digest)
source = (root / "java/docs/evidence/stock_lectern_recheck_fixture.calx.in").read_text()
source = source.replace("@NATIVE_COMPARATOR_FUNCTIONS@", functions).replace("@NATIVE_NOTIFY_FUNCTIONS@", notify)
source = source.replace("@NATIVE_DIODE_POSITIVE@", prefix)
(root / "src/stock_lectern_recheck_fixture.calx").write_text(source)
print("native comparator source SHA-256", digest)
