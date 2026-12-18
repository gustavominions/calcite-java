#!/usr/bin/env python3
"""Pack pinned spawn collision-state selectors and flags without duplicating geometry."""
import argparse
import base64
from pathlib import Path
import re
import struct
import subprocess
import textwrap
import zlib


PIN = "2246d8100a78d9ab7784a3907e5d95fb0e051c80"


def array(text, marker):
    part = text.split(marker, 1)[1].split("]", 1)[0]
    return [int(n) for n in re.findall(r"-?\d+", part)]


def function(text, name):
    return text.split(f"pub fn {name}()", 1)[1].split("\npub fn ", 1)[0]


def encoded(text):
    alphabet = re.search(r'let alphabet = "([^"]*)"', text)[1]
    lines = text.split('let lines: List<String> = [', 1)[1].split("\n    ]", 1)[0]
    return alphabet, "\n".join(re.findall(r'^\s*"([^"]*)",\s*$', lines, re.MULTILINE))


def decode(text, prefix, stride):
    alphabet, lines = encoded(text)
    dictionary = [int(n) for n in re.search(r"let values:[^\n]*?\[([^\]]+)\]", text)[1].split(",")]
    digits = {c: i for i, c in enumerate(alphabet)}
    result = []
    for line in lines.splitlines():
        stream = iter(line)
        for c in stream:
            digit = digits[c]
            if digit >= prefix:
                digit = prefix + (digit - prefix) * stride + digits[next(stream)]
            result.append(dictionary[digit])
    return result


def generate(upstream):
    actual = subprocess.check_output(["git", "-C", upstream, "rev-parse", "HEAD"], text=True).strip()
    if actual != PIN:
        raise ValueError(f"expected Calcite {PIN}, got {actual}")
    folder = upstream / "src/world"
    spawn = (folder / "collision_shapes.calx").read_text()
    movement = (folder / "movement_shapes.calx").read_text()
    flag_src = (folder / "block_flags.calx").read_text()
    starts = array(function(spawn, "shape_starts"), "return [")
    # Geometry boxes and IDs can be reused only if the independently generated tables agree.
    if starts != array(function(movement, "shape_starts"), "return [") or array(
            function(spawn, "shape_boxes"), "return [") != array(function(movement, "shape_boxes"), "return ["):
        raise ValueError("spawn and movement use different shape coordinates")
    shapes = decode(function(spawn, "state_shapes"), 87, 90)
    flags = decode(function(flag_src, "state_flags"), 89, 90)
    if len(shapes) != 37840 or len(flags) != len(shapes) or max(shapes) >= len(starts) - 1:
        raise ValueError("invalid 26.4.1 spawn table")
    top = 512
    large = 1024
    entries = [shape | (int(bool(flag & top)) << 9) | (int(bool(flag & large)) << 10)
               for shape, flag in zip(shapes, flags)]
    data = b"CSC1" + struct.pack(">IH", len(entries), len(starts) - 1) + struct.pack(f">{len(entries)}H", *entries)
    return "\n".join(textwrap.wrap(base64.b64encode(zlib.compress(data, 9)).decode("ascii"), 96)) + "\n"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("upstream", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    args.output.write_text(generate(args.upstream), encoding="ascii")
