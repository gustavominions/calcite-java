#!/usr/bin/env python3
"""Derive saved component presence, rarity and jukebox songs from pinned MIT Calcite item_defaults.calx."""
import argparse
import json
import re
from pathlib import Path


def objects(source):
    for line in source.splitlines():
        if r'"\{' not in line:
            continue
        text = line.strip().rstrip(',').replace(r'\{', '{').replace(r'\}', '}')
        yield json.loads(json.loads(text))


def generate(source, output):
    shared = next(objects(source.split('pub fn block_named_items', 1)[0].replace('return ', '')))
    body = source.split('pub fn item_patches()', 1)[1].split('    ]', 1)[0]
    patches = list(objects(body))
    if len(patches) != 1686:
        raise ValueError('Wrong 26.4.1 item count')
    lines = ['# Saved component presence; upstream Calcite MIT, pinned 26.4.1; item-ID order.',
             '# P<TAB>profile id<TAB>rarity or -<TAB>jukebox song or -<TAB>sorted component paths present',
             '# I<TAB>ordered profile ids, one per stock item id']
    profiles = {}
    indices = []
    for patch in patches:
        active = dict(shared)
        for name, value in patch.items():
            if name.startswith('!'):
                del active[name[1:]]
            else:
                active[name] = value
        # Built from the item's name by the upstream defaults reader independent of the patches.
        active.update({'minecraft:item_model': True, 'minecraft:item_name': True})
        if any(not name.startswith('minecraft:') for name in active):
            raise ValueError('Unexpected non-stock component')
        key = (active.get('minecraft:rarity', '-'), active.get('minecraft:jukebox_playable', '-'), ','.join(sorted(name[10:] for name in active)))
        if key not in profiles:
            profiles[key] = len(profiles)
            lines.append('\t'.join(('P', str(profiles[key]), *key)))
        indices.append(str(profiles[key]))
    lines.extend('I\t'+','.join(indices[i:i+64]) for i in range(0,len(indices),64))
    output.write_bytes(('\n'.join(lines)+'\n').encode())


if __name__ == '__main__':
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument('pinned_item_defaults_calx', type=Path)
    args.add_argument('output', type=Path)
    params = args.parse_args()
    generate(params.pinned_item_defaults_calx.read_text(), params.output)
