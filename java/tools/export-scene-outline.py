#!/usr/bin/env python3
"""Export the exact pinned Calx 26.4.1 raw outline, offset and fluid state tables.

Input is a local original Calcite checkout; no runtime or downloadable assets.
Raw selection geometry is shared with render.shapes; rendering still clamps its own projection.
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
    parser.add_argument("--legacy-render", action="store_true", help="reproduce the former sealed clamped renderer payload")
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
    # Native Outlines.state_boxes order, without the renderer's deliberate clamping.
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
            parts.extend((max(0.0,v) if k<3 else min(1.0,v)) if args.legacy_render else v for k,v in enumerate(box))
        packed_starts.append(len(parts)//6)
    raw = struct.pack('>III',0x53434e31 if args.legacy_render else 0x53434e32,37840,866)
    raw += struct.pack('>'+'H'*len(shape),*shape) + bytes(fluid)
    raw += struct.pack('>'+'H'*len(packed_starts),*packed_starts)
    raw += struct.pack('>'+'d'*len(parts),*parts)
    if not args.legacy_render:
        flags = args.upstream / "src/world/block_flags.calx"
        offsets = args.upstream / "src/world/fluid_faces.calx"
        if digest(flags) != "ee1ab31b0976b0de3787bfffa3b684f445fd5cd9518dd3f3ab3a69af8a8b009f" or digest(offsets) != "92e22e7f16d085ccc6b41520e1b46c83cad5d9d018b68de94088d55d24d7365b":
            raise ValueError("expected pinned native offset and flag tables")
        moved = arr(function(text, "moved_states"), "return")
        flag_values = states(flags.read_text(), "state_flags", 89)
        # Native Outlines only asks Facts.offset for these states; Facts.offset
        # in turn requires OFFSET and the block's authored profile.
        if len(moved) != 110 or any(not (flag_values[state] & 2048) for state in moved):
            raise ValueError("unexpected outline moved-state facts")
        rows = arr(function(offsets.read_text(), "offset_blocks"), "return")
        if len(rows) != 39*4:
            raise ValueError("unexpected offset profile table")
        raw += struct.pack('>H',len(moved)) + struct.pack('>'+'H'*len(moved),*moved)
        raw += struct.pack('>H',len(rows)//4)
        for k in range(0,len(rows),4):
            raw += struct.pack('>HBII',*rows[k:k+4])
    encoded = base64.b64encode(zlib.compress(raw,9)).decode()
    args.output.write_text('\n'.join(encoded[i:i+100] for i in range(0,len(encoded),100))+'\n')
    print(len(shape), "states", len(parts)//6, "boxes; payload sha256", hashlib.sha256(raw).hexdigest())

if __name__ == "__main__":
    main()
