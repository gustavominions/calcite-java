#!/usr/bin/env python3
"""Package the direct official native post-vegetation support receipt only.

First run native_saved_post_vegetation.calx with the official stock jar;
the remainder of its output is the separate actual Level shape witness.
"""
import argparse
import gzip
import pathlib
import struct

parser = argparse.ArgumentParser()
parser.add_argument("native", type=pathlib.Path)
parser.add_argument("resource", type=pathlib.Path)
parser.add_argument("--check", action="store_true")
args = parser.parse_args()
raw = args.native.read_bytes()
magic, types, states, groups, owners = struct.unpack_from("<5I", raw)
if magic != 0x50564547 or states != 37840 or not (0 < owners <= types and 0 < groups <= 128):
    raise ValueError("not an official stock vegetation source receipt")
size = 20 + owners * 16 + groups * states
if len(raw) < size + 4:
    raise ValueError("incomplete native support receipt")
content = raw[:size]
if args.check:
    if gzip.decompress(args.resource.read_bytes()) != content:
        raise ValueError("packaged support table differs from native source")
else:
    args.resource.write_bytes(gzip.compress(content, compresslevel=9, mtime=0))
print(f"{owners} native owners, {groups} support groups, {size} exact support receipt bytes")
