#!/usr/bin/env python3
"""Extract stock consumption defaults from the pinned Calcite item table."""
import argparse
import json
from pathlib import Path


def objects(source):
    for line in source.splitlines():
        if r'"\{' in line:
            literal = line.strip().removeprefix('return ').removesuffix(';').rstrip(',').replace(r'\{', '{').replace(r'\}', '}')
            yield json.loads(json.loads(literal))


def generate(source, output):
    shared = next(objects(source.split('pub fn block_named_items', 1)[0]))
    patches = list(objects(source.split('pub fn item_patches()', 1)[1].split('    ]', 1)[0]))
    if len(patches) != 1686:
        raise ValueError('unexpected item table size')
    lines = ['# Stock consumables from Calcite 26.4.1, indexed by item ID.']
    for item, patch in enumerate(patches):
        components = dict(shared)
        for key, value in patch.items():
            if key.startswith('!'):
                components.pop(key[1:], None)
            else:
                components[key] = value
        if 'minecraft:consumable' in components:
            selected = {key: components[key] for key in ('minecraft:consumable', 'minecraft:use_remainder',
                        'minecraft:use_cooldown') if key in components}
            lines.append(str(item) + '\t' + json.dumps(selected, separators=(',', ':'), ensure_ascii=True))
    output.write_text('\n'.join(lines) + '\n', encoding='utf-8')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    generate(args.source.read_text(encoding='utf-8'), args.output)
