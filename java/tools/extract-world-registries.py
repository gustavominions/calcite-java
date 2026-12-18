#!/usr/bin/env python3
"""Encode Java block-state schemas and registry names from pinned Calcite and Mojang tables."""
import argparse
import hashlib
import io
import json
import math
import pathlib
import re
import struct
from zipfile import ZipFile


def get_list(source, expression):
    return json.loads(re.search(expression, source, re.MULTILINE).group(1))


def generate(upstream, bundle):
    metadata = json.loads((upstream / 'oracle/versions.json').read_text())['26.4.1']
    if hashlib.sha1(bundle).hexdigest() != metadata['sha1']:
        raise ValueError('Expected the original pinned Mojang server bundle')
    with ZipFile(io.BytesIO(bundle)) as outer:
        inner = outer.read('META-INF/versions/26.4.1/server-26.4.1.jar')
    with ZipFile(io.BytesIO(inner)) as jar:
        prefix = 'data/minecraft/worldgen/biome/'
        biomes = sorted(n.removeprefix(prefix).removesuffix('.json')
                        for n in jar.namelist() if n.startswith(prefix) and n.endswith('.json'))

    builtins = (upstream / 'src/registry/builtin.calx').read_text()
    states = (upstream / 'src/world/blocks.calx').read_text()
    blocks = get_list(builtins, r'^\s*5 => (\[[^\n]+?\]),?$')
    entities = get_list(builtins, r'^\s*11 => (\[[^\n]+?\]),?$')

    def array(function):
        return get_list(states, rf'fn {function}\(\)[^\n]*\n\s+return (\[[^\n]+\])')

    begins, defaults = array('first_states'), array('default_offsets')
    prop_names, prop_values = array('property_names'), array('property_values')
    prop_starts, props = array('property_starts'), array('block_properties')
    total = 37840
    if len(biomes) != 68 or len(blocks) != len(begins) or len(blocks) != len(defaults) or len(prop_starts) != len(blocks) + 1:
        raise ValueError('Incorrect 26.4.1 registry lengths')
    if len(prop_names) != len(prop_values):
        raise ValueError('Inconsistent state schemas')
    result = bytearray(b'CST1')
    result.extend(struct.pack('>IHHHH', total, len(blocks), len(prop_names), len(biomes), len(entities)))

    def ascii_utf(text):
        data = text.encode('ascii')
        result.extend(struct.pack('>H', len(data)))
        result.extend(data)

    for name, values in zip(prop_names, prop_values):
        ascii_utf(name)
        result.extend(struct.pack('>H', len(values)))
        for value in values:
            ascii_utf(value)
    for i, name in enumerate(blocks):
        prop_ids = props[prop_starts[i]:prop_starts[i+1]]
        cardinality = math.prod(len(prop_values[id]) for id in prop_ids)
        next_state = begins[i+1] if i+1 < len(begins) else total
        if next_state - begins[i] != cardinality or defaults[i] >= cardinality:
            raise ValueError(f'{name} has invalid state cardinality')
        ascii_utf(name)
        result.extend(struct.pack('>IHB', begins[i], defaults[i], len(prop_ids)))
        result.extend(struct.pack(f'>{len(prop_ids)}H', *prop_ids))
    for name in biomes + entities:
        ascii_utf(name)
    return result


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('upstream', type=pathlib.Path)
    p.add_argument('mojang_server_bundle', type=pathlib.Path)
    p.add_argument('output', type=pathlib.Path)
    args = p.parse_args()
    args.output.write_bytes(generate(args.upstream, args.mojang_server_bundle.read_bytes()))


if __name__ == '__main__':
    main()
