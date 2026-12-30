#!/usr/bin/env python3
"""Extract the exact pinned native generator pack functions for a compact reference build.
Only to_chunk_view's visibility changes. Its body and dependencies are untouched.
Usage: script UPSTREAM OUTPUT_CALX
"""
import hashlib,sys
from pathlib import Path
path=Path(sys.argv[1])/'src/worldgen/generator.calx'
raw=path.read_bytes()
if hashlib.sha256(raw).hexdigest()!='0daebc74525b71ae7d4388ec07633a52607d7d97ad6f9115464ac81ccc20164a':
    raise SystemExit('unpinned native generator source')
s=raw.decode()
functions=[]
for fn in ('unsafe fn pack_section_4bit_u16(', 'fn biome_container_from_quarts(', 'fn to_chunk_view(', 'fn to_chunk_wide(', 'fn pack_section_wide('):
    a=s.index(fn);b=s.index('\n}',a)+2;body=s[a:b]
    if fn.startswith('fn to_chunk_view('):body='pub '+body
    functions.append(body)
header='''module stock_generated_section_source
import std.palette.{BitStorage,Packed,PalettedContainer}
import world.chunk.{AIR_STATE,BlockStates,Chunk,Section,WORLD_SURFACE,OCEAN_FLOOR,MOTION_BLOCKING,MOTION_BLOCKING_NO_LEAVES,hash_u16_section,hash_u32_section}
import world.block_palette.{BlockContainer}
import world.biome_palette.{BiomeContainer}
import worldgen.terrain.{Filled}
'''
Path(sys.argv[2]).write_text(header+'\n\n'.join(functions)+'\n')
