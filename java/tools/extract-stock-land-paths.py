#!/usr/bin/env python3
"""Extract static LAND computation bits from the pinned Calx PathStates."""
import gzip
import importlib.util
import re
import subprocess
import sys
from pathlib import Path

REVISION = "0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0"
upstream, output = sys.argv[1:]
source = subprocess.check_output(
    ["git", "-C", upstream, "show", f"{REVISION}:src/world/entity_facts.calx"], text=True)
source = source.split("pub fn state_path_facts()", 1)[1].split("\npub fn ", 1)[0]
values = [int(v) for v in re.search(r"let values: List<u32> = \[([^\]]+)", source)[1].split(",")]
alphabet = re.search(r'let alphabet = "([^"]*)"', source)[1]
lines = source.split("let lines: List<String> = [", 1)[1].split("\n    ]", 1)[0]
digits = {c: i for i, c in enumerate(alphabet)}
facts = []
for line in re.findall(r'^\s*"([^"]*)",\s*$', lines, re.M):
    stream = iter(line)
    for c in stream:
        i = digits[c]
        if i == 89:
            i += digits[next(stream)]
        facts.append(values[i])
# LAND occupies the lowest two bits. Every stock entry in this revision
# is NEVER or ALWAYS, so no fluid-conditioned computation is omitted.
assert len(facts) == 37840 and {v & 3 for v in facts} == {0, 1}
out = bytearray(len(facts) // 8)
for i, v in enumerate(facts):
    out[i >> 3] |= (v & 1) << (i & 7)


# The bounded ordinary partial-shape subset must have the same actual
# native spawn and movement geometry, not merely identical dimensions.
# Reuse the source-table decoder, pinning both inputs to this same revision.
spec = importlib.util.spec_from_file_location("collision", Path(__file__).with_name("extract-spawn-collision.py"))
collision = importlib.util.module_from_spec(spec)
spec.loader.exec_module(collision)
tables = []
for kind in ("collision_shapes", "movement_shapes"):
    table = subprocess.check_output(
        ["git", "-C", upstream, "show", f"{REVISION}:src/world/{kind}.calx"], text=True)
    starts = collision.array(collision.function(table, "shape_starts"), "return [")
    boxes = collision.array(collision.function(table, "shape_boxes"), "return [")
    states = collision.decode(collision.function(table, "state_shapes"), 87, 90)
    assert len(states) == len(facts)
    tables.append((starts, boxes, states))
a, b = tables
assert a[:2] == b[:2]
# 26.4.1 farmland, snow, lily pad, dirt path, moss carpet.
for state in (*range(6875, 6883), *range(8589, 8597), 11067, 17621, 35780):
    shape = a[2][state]
    assert shape == b[2][state]
    assert all(16 <= c <= 48 for c in a[1][a[0][shape]*6:a[0][shape+1]*6])

Path(output).write_bytes(gzip.compress(bytes(out), mtime=0))
