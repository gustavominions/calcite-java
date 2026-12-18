#!/usr/bin/env python3
"""Build chunk flags and heightmap classifications from pinned Calcite tables and Mojang tags."""
import argparse
import hashlib
import io
import json
import pathlib
import re
import runpy
import struct
from zipfile import ZipFile

parse = runpy.run_path(str(pathlib.Path(__file__).with_name('extract-light-table.py')))


def generate(upstream, bundle):
    release = json.loads((upstream / 'oracle/versions.json').read_text())['26.4.1']
    if hashlib.sha1(bundle).hexdigest() != release['sha1']:
        raise ValueError('Expected the untouched 26.4.1 server bundle from oracle/versions.json')
    with ZipFile(io.BytesIO(bundle)) as outer:
        inner = outer.read('META-INF/versions/26.4.1/server-26.4.1.jar')
    with ZipFile(io.BytesIO(inner)) as jar:
        def members(name, active=frozenset()):
            if name in active:
                raise ValueError(f'Cyclic block tag {name}')
            ns, base = name.split(':', 1)
            raw = json.loads(jar.read(f'data/{ns}/tags/block/{base}.json'))
            result = set()
            for value in raw['values']:
                key = value if isinstance(value, str) else value['id']
                if key.startswith('#'):
                    result.update(members(key[1:], active | {name}))
                else:
                    result.add(key)
            return result

        motion = members('minecraft:blocks_motion_in_heightmap')
        no_leaves = members('minecraft:blocks_motion_in_heightmap_no_leaves')
        biomes = sorted(p for p in jar.namelist()
                        if p.startswith('data/minecraft/worldgen/biome/') and p.endswith('.json'))
        plains = biomes.index('data/minecraft/worldgen/biome/plains.json')
    builtin = (upstream / 'src/registry/builtin.calx').read_text()
    raw_names = re.search(r'^\s*5 => (\[[^\n]+?\]),?$', builtin, re.MULTILINE).group(1)
    blocks = json.loads(raw_names)
    states = (upstream / 'src/world/blocks.calx').read_text()
    firsts = parse['first_list'](states, 'return')
    flag_src = (upstream / 'src/world/block_flags.calx').read_text()
    flag_palette = parse['first_list'](flag_src, 'let values')
    chars, digit = parse['lines_and_alphabet'](flag_src)
    values = []
    it = iter(chars)
    for c in it:
        d = digit[c]
        values.append(flag_palette[d if d != 89 else 89 + digit[next(it)]])
    if len(blocks) != len(firsts) or len(values) != 37840 or len(biomes) != 68:
        raise ValueError('Unexpected 26.4.1 registries')
    packed = []
    for idx, name in enumerate(blocks):
        identifier = name if ':' in name else 'minecraft:' + name
        end = firsts[idx+1] if idx+1 < len(firsts) else len(values)
        h0 = ((1<<2)|(1<<3)|(1<<4) if identifier in motion else 0) | ((1<<5) if identifier in no_leaves else 0)
        for flag in values[firsts[idx]:end]:
            h = h0 | (0 if flag & 1 else 3) | (48 if flag & 4 else 0)
            packed.append((h<<4)|(flag & 15))
    return b'CCT1' + struct.pack('>IHH', len(packed), len(biomes), plains) + struct.pack(f'>{len(packed)}H', *packed)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('upstream', type=pathlib.Path)
    parser.add_argument('mojang_server_bundle', type=pathlib.Path)
    parser.add_argument('output', type=pathlib.Path)
    args = parser.parse_args()
    args.output.write_bytes(generate(args.upstream, args.mojang_server_bundle.read_bytes()))


if __name__ == '__main__':
    main()
