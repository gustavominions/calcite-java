#!/usr/bin/env python3
"""Exact static cell-contained dry stock spawn geometry from native 26.4.1 tables."""
import gzip
import hashlib
import importlib.util
from pathlib import Path
import sys

EXPECTED = {
    "collision_shapes": "e359147bc9d7a934cbdc8774a8dd98eca4a81655233cf7c2c6e595c1cd95f2bc",
    "movement_shapes": "f85740ba821b36facc0f8360546532d89b8432c9d97a7525c581ff7804674978",
    "block_flags": "ee1ab31b0976b0de3787bfffa3b684f445fd5cd9518dd3f3ab3a69af8a8b009f",
}

def generate(upstream, decoder_path):
    spec = importlib.util.spec_from_file_location("collision", decoder_path)
    decoder = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(decoder)
    sources = {}
    for name, expected in EXPECTED.items():
        data = (upstream / "src/world" / (name + ".calx")).read_bytes()
        if hashlib.sha256(data).hexdigest() != expected:
            raise ValueError("not the pinned native 0a957126 " + name)
        sources[name] = data.decode()
    def shapes(kind):
        source = sources[kind]
        starts = decoder.array(decoder.function(source, "shape_starts"), "return [")
        boxes = decoder.array(decoder.function(source, "shape_boxes"), "return [")
        states = decoder.decode(decoder.function(source, "state_shapes"), 87, 90)
        return starts, boxes, states
    a, b = shapes("collision_shapes"), shapes("movement_shapes")
    if a[:2] != b[:2]:
        raise ValueError("spawn and movement shape coordinates differ")
    starts, boxes, collision = a
    movement = b[2]
    flags = decoder.decode(decoder.function(sources["block_flags"], "state_flags"), 89, 90)
    assert len(collision) == len(movement) == len(flags) == 37840
    out = bytearray()
    for i, (shape, other, flag) in enumerate(zip(collision, movement, flags)):
        # Fluid, block entity, large/contextual collisions and positional
        # offsets remain outside this newly proven dry static lane.
        if flag & (4 | 256 | 1024 | 2048) or shape != other or 24892 <= i <= 24923 or i == 32595:
            out.append(255)
            continue
        row = boxes[starts[shape] * 6: starts[shape + 1] * 6]
        if any(v < 16 or v > 48 for v in row):
            out.append(255)
        elif not row:
            out.append(0)
        elif row == [16, 16, 16, 48, 48, 48]:
            out.append(1)
        else:
            out.append(2)
    return bytes(out)

if __name__ == "__main__":
    repo, output = map(Path, sys.argv[1:3])
    decoder = Path(sys.argv[3]) if len(sys.argv) == 4 else Path(__file__).with_name("extract-spawn-collision.py")
    raw = generate(repo, decoder)
    Path(output).write_bytes(gzip.compress(raw, mtime=0))
    print("classification", {n: raw.count(n) for n in (0, 1, 2, 255)}, "sha256", hashlib.sha256(raw).hexdigest())
