#!/usr/bin/env python3
"""Export the exact pinned Calx 26.4.1 scene outline and fluid state tables.

Input is a local original Calcite checkout; no runtime or downloadable assets.
Only the generated tables needed by render.shapes and render.world are packed.
"""
import argparse
import base64
import hashlib
import re
import struct
from pathlib import Path
import zlib

def function(text, name):
    start = text.index('pub fn ' + name + '(')
    return text[start:text.index('\n}\n', start)+2]

def arr(text, what, floats=False):
    match = re.search(what + r'\s*\[(.*?)\]', text, re.S)
    if not match:
        raise ValueError(what)
    return [float(v) if floats else int(v) for v in match.group(1).split(',') if v.strip()]

def states(text, name, threshold):
    text = function(text, name)
    values = arr(text, r'let values: List<u(?:16|32)> =')
    digits = {c: i for i, c in enumerate(re.search(r'let alphabet = "([^"]+)"', text).group(1))}
    lines = re.search(r'let lines: List<String> = \[(.*?)\n    \]', text, re.S).group(1)
    result = []
    for line in re.findall(r'"([^"]*)"', lines):
        i = 0
        while i < len(line):
            d = digits[line[i]]
            i += 1
            if d >= threshold:
                d = threshold + (d - threshold) * 90 + digits[line[i]]
                i += 1
            result.append(values[d])
    if len(result) != 37840:
        raise ValueError("state count")
    return result

def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("upstream", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    outlines = args.upstream / "src/world/outline_shapes.calx"
    facts = args.upstream / "src/world/block_facts.calx"
    outline_sha, fluid_sha = digest(outlines), digest(facts)
    if outline_sha != "43503d2899b9fcef2cb8e6bba55373056ad678cd7290f15b5ea1fc84ccb55a29" or fluid_sha != "9fe92b9319be1c30b3ab9f1ac1570c4397e1d607a7aa2df4004f2e679671de43":
        raise ValueError("expected pinned 0a95712650 native outline and block facts tables")
    print("outline source", outline_sha, "fluid source", fluid_sha)
    text = outlines.read_text()
    shape = states(text, "state_shapes", 81)
    fluid = states(facts.read_text(), "state_fluids", 89)
    starts = arr(function(text, "shape_starts"), "return")
    boxes = arr(function(text, "shape_boxes"), "return")
    exact = arr(function(text, "exact_shapes"), "return")
    exact_starts = arr(function(text, "exact_starts"), "return")
    exact_boxes = arr(function(text, "exact_boxes"), "return", True)
    if (len(starts),len(boxes),len(exact),len(exact_boxes),max(shape)) != (867,2396*6,4,38*6,865):
        raise ValueError("unexpected outline table")
    # The same order and clamping as render.shapes.Shapes.new.
    packed_starts=[0]
    parts=[]
    for idx in range(866):
        combined = [tuple((v-16)/32 for v in boxes[6*i:6*i+6])
                    for i in range(starts[idx], starts[idx+1])]
        for e, n in enumerate(exact):
            if n == idx:
                combined += [tuple(exact_boxes[6*i:6*i+6])
                             for i in range(exact_starts[e], exact_starts[e+1])]
        for box in combined:
            parts.extend(max(0.0,v) if k<3 else min(1.0,v) for k,v in enumerate(box))
        packed_starts.append(len(parts)//6)
    raw = struct.pack('>III',0x53434e31,37840,866)
    raw += struct.pack('>'+'H'*len(shape),*shape) + bytes(fluid)
    raw += struct.pack('>'+'H'*len(packed_starts),*packed_starts)
    raw += struct.pack('>'+'d'*len(parts),*parts)
    encoded = base64.b64encode(zlib.compress(raw,9)).decode()
    args.output.write_text('\n'.join(encoded[i:i+100] for i in range(0,len(encoded),100))+'\n')
    print(len(shape), "states", len(parts)//6, "boxes; payload sha256", hashlib.sha256(raw).hexdigest())

if __name__ == "__main__":
    main()
