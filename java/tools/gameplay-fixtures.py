#!/usr/bin/env python3
"""Repacks the MIT upstream Calcite movement table and oracle cases, with values intact."""
from pathlib import Path
import argparse
import re
import struct

ap = argparse.ArgumentParser()
ap.add_argument("upstream", type=Path, help="Pinned upstream Calcite checkout")
ap.add_argument("output", type=Path, help="Java port root")
a = ap.parse_args()
source = (a.upstream / "src/world/movement_shapes.calx").read_text()

def sections(name, marker):
    function = source.split("pub fn " + name + "()", 1)[1].split("\npub fn ", 1)[0]
    return function.split(marker, 1)[1].split("]", 1)[0]

def seq(text):
    return [int(n) for n in re.findall(r"-?\d+", text)]

def ret(name):
    return seq(sections(name, "return ["))

state_fn = source.split("pub fn state_shapes()", 1)[1].split("\npub fn ", 1)[0]
dictionary = seq(state_fn.split("let values: List<u16> = [", 1)[1].split("]", 1)[0])
lines = state_fn.split("let lines: List<String> = [", 1)[1].split("\n    ]", 1)[0]
alphabet = re.search(r'let alphabet = "([^"]+)"', state_fn)[1]
encoded = "".join(re.findall(r'"([^"]*)"', lines))
index = dict(zip(alphabet, range(len(alphabet))))
shape_ids, i = [], 0
while i < len(encoded):
    first = index[encoded[i]]
    if first >= 87:
        shape_ids.append(dictionary[87 + (first - 87) * 90 + index[encoded[i + 1]]])
        i += 2
    else:
        shape_ids.append(dictionary[first])
        i += 1

box_starts, boxes = ret("shape_starts"), ret("shape_boxes")
grid_starts, lines = ret("grid_starts"), ret("grid_lines")
blocks, factors, cases = ret("factor_blocks"), ret("factors"), ret("collide_cases")
assert len(grid_starts) == (len(box_starts) - 1) * 3 + 1
assert len(boxes) == 6 * box_starts[-1] and len(lines) == grid_starts[-1]
assert len(blocks) * 5 == len(factors) and len(cases) % 10 == 0
assert 0 <= min(shape_ids) <= max(shape_ids) < len(box_starts) - 1
def array(stream, fmt, values):
    stream.write(struct.pack(">I", len(values)))
    stream.write(struct.pack(">" + fmt * len(values), *values))

main = a.output / "src/main/resources/calcite/game/movement-shapes-26.4.1.bin"
test = a.output / "src/test/resources/calcite/game/movement-oracle-26.4.1.bin"
for dest in (main, test):
    dest.parent.mkdir(parents=True, exist_ok=True)
with main.open("wb") as out:
    out.write(b"CGM1")
    for code, values in (("H", shape_ids), ("H", box_starts), ("B", boxes),
                         ("H", grid_starts), ("B", lines), ("I", blocks), ("I", factors)):
        array(out, code, values)
with test.open("wb") as out:
    out.write(b"CGO1")
    array(out, "q", cases)
print(f"states={len(shape_ids)} shapes={len(box_starts)-1} boxes={len(boxes)//6} oracle_cases={len(cases)//10}")

# Published per-tick model states, not values emitted by the Java implementation.
orb_source = (a.upstream / "src/test/experience_orb.calx").read_text()
orb = a.output / "src/test/resources/calcite/game/orb-oracle-26.4.1.bin"
with orb.open("wb") as out:
    out.write(b"CGO2")
    for name in ("falling", "following"):
        body = orb_source.split("\nfn " + name + "(", 1)[1]
        values = seq(body.split("let want: List<i64> = [", 1)[1].split("]", 1)[0])
        assert len(values) % 8 == 0
        array(out, "q", values)

block_source = (a.upstream / "src/world/block_facts.calx").read_text()
destroy = block_source.split("\npub fn destroy_speeds()", 1)[1].split("let speeds: List<f32> = [", 1)[1].split("]", 1)[0]
values = [float(x) for x in re.findall(r"(-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)f32", destroy)]
needs = block_source.split("\npub fn needs_tool_blocks()", 1)[1].split("let blocks: List<u32> = [", 1)[1].split("]", 1)[0]
required = seq(needs)
assert 0 < min(required) <= max(required) < len(values)
with (a.output / "src/main/resources/calcite/game/mining-26.4.1.bin").open("wb") as out:
    out.write(b"CGM2")
    array(out, "f", values)
    array(out, "I", required)
print(f"mining_blocks={len(values)} tool_required={len(required)}")

path_source = (a.upstream / "src/world/entity_facts.calx").read_text()
path_function = path_source.split("\npub fn vanilla_path_types()", 1)[1].split("\npub fn ", 1)[0]
path_values = seq(path_function.split("let values: List<u32> = [", 1)[1].split("]", 1)[0])
path_lines = path_function.split("let lines: List<String> = [", 1)[1].split("\n    ]", 1)[0]
path_alphabet = re.search(r'let alphabet = "([^"]+)"', path_function)[1]
path_digits = {char: i for i, char in enumerate(path_alphabet)}
path_chars = "".join(re.findall(r'"([^"]*)"', path_lines))
path_states, i = [], 0
while i < len(path_chars):
    digit = path_digits[path_chars[i]]
    i += 1
    if digit == 89:
        digit += path_digits[path_chars[i]]
        i += 1
    path_states.append(path_values[digit])
assert len(path_states) == len(shape_ids)
with (a.output / "src/main/resources/calcite/game/path-states-26.4.1.bin").open("wb") as out:
    out.write(b"CGP1")
    array(out, "B", path_states)
print(f"path_states={len(path_states)}")
