#!/usr/bin/env python3
"""Compile pinned base pack climate graphs to numeric postorder tables."""
import argparse
import gzip
import hashlib
import io
import json
from pathlib import Path
from zipfile import ZipFile

BUNDLE_SHA1 = '20079a472e74225dc17f924ae69eb7710b372f58'
FIELDS = ('temperature', 'vegetation', 'continents', 'erosion', 'depth', 'ridges')


def compile_archive(server):
    root = 'data/minecraft/worldgen/'
    tag_root = 'data/minecraft/tags/worldgen/biome/'
    noise, noise_index, nodes, interned, known = [], {}, [], {}, {}
    values = set(server.namelist())

    def load(path):
        return json.loads(server.read(path))

    def register(n):
        k = json.dumps(n, separators=(',', ':'), ensure_ascii=True)
        if k not in interned:
            interned[k] = len(nodes)
            nodes.append(n)
        return interned[k]

    def noise_id(key):
        assert key.startswith('minecraft:')
        if key in noise_index:
            return noise_index[key]
        d = load(root + 'noise/' + key.split(':', 1)[1] + '.json')
        n = len(noise)
        noise_index[key] = n
        norm = {False: 0, True: 1, 'legacy': 2}.get(d.get('normalize', True))
        assert norm in (0,1,2), d
        noise.append([key, d['base_amplitude'], d['base_octave'], d['octave_count'], norm, d.get('amplitude_modifiers', [])])
        return n

    def spline(v):
        if isinstance(v, (float, int)):
            return register(['v', v])
        return register(['s', node(v['coordinate']),
                         [[p['location'],p['derivative'],spline(p['value'])] for p in v['points']]])

    def node(v):
        if isinstance(v, (float, int)):
            return register(['v', v])
        if isinstance(v, str):
            assert v.startswith('minecraft:')
            if v not in known:
                known[v] = node(load(root+'density_function/'+v.split(':',1)[1]+'.json'))
            return known[v]
        t = v['type'].split(':',1)[1]
        if t == 'cache':
            return node(v['input'])
        if t == 'noise':
            return register(['n', noise_id(v['noise']), v['xz_scale'], v['y_scale'],
                             *[node(v.get('shift_'+a,0.0)) for a in 'xyz']])
        if t in ('shift_a','shift_b'):
            return register(['a' if t == 'shift_a' else 'b', noise_id(v['noise'])])
        if t == 'gradient':
            return register(['g', 'xyz'.index(v['axis']), v['from_coordinate'], v['to_coordinate'],
                             v['from_value'],v['to_value'], ('clamp','repeat','mirrored').index(v.get('tiling','clamp'))])
        if t == 'lerp':
            return register(['l',node(v['alpha']),node(v['first']),node(v['second'])])
        if t == 'blend_alpha':
            return node(1.0)
        if t == 'blend_offset':
            return node(0.0)
        if t == 'spline':
            return spline(v['spline'])
        if t in ('add','sub','max','mul'):
            return register([t,node(v['left']),node(v['right'])])
        if t == 'abs':
            return register(['abs',node(v['input'])])
        if t == 'slice':
            return register(['slice', 'xyz'.index(v['axis']), v['coordinate'], node(v['input'])])
        if t == 'clamp':
            return register(['clamp',node(v['input']),v['min'],v['max']])
        if t == 'distance_to_point':
            metric = ('euclidean','squared_euclidean','manhattan','chebyshev').index(v['metric'])
            return register(['d',*v['point'],metric])
        if t == 'end_outer_islands':
            return register(['end'])
        raise ValueError(t)

    settings = {}
    for path in sorted(values):
        if path.startswith(root+'noise_settings/') and path.endswith('.json'):
            key = 'minecraft:'+path[len(root+'noise_settings/'):-5]
            d = load(path)
            settings[key]=[d.get('legacy_random_source',False),*[node(d['noise_router'][f]) for f in FIELDS]]

    tags = {}
    def tag(name):
        if name in tags:
            return tags[name]
        assert name.startswith('minecraft:')
        path = tag_root+name.split(':',1)[1]+'.json'
        out = {}
        for v in load(path)['values']:
            if isinstance(v,dict):
                v = v['id']
            if v.startswith('#'):
                for member in tag(v[1:]):
                    out.setdefault(member,None)
            else:
                out.setdefault(v,None)
        tags[name] = list(out)
        return tags[name]

    for path in sorted(values):
        if path.startswith(tag_root) and path.endswith('.json'):
            tag('minecraft:'+path[len(tag_root):-5])
    return [settings, nodes, noise, tags]


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('bundle',type=Path)
    p.add_argument('output',type=Path)
    a = p.parse_args()
    with a.bundle.open('rb') as stream:
        if hashlib.file_digest(stream,'sha1').hexdigest()!=BUNDLE_SHA1:
            raise ValueError('incorrect 26.4.1 server bundle')
    with ZipFile(a.bundle) as outer, ZipFile(io.BytesIO(outer.read('META-INF/versions/26.4.1/server-26.4.1.jar'))) as server:
        data = compile_archive(server)
    with a.output.open('wb') as stream, gzip.GzipFile(filename='',mode='wb',fileobj=stream,mtime=0) as zipped:
        zipped.write(json.dumps(data,ensure_ascii=True,separators=(',',':')).encode('utf-8'))


if __name__=='__main__':
    main()
