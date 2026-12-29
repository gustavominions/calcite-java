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


def compile_archive(server, terrain=False, blend=False, native_noise_order=False):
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
        noise.append([key, d.get('base_amplitude',1.0), d['base_octave'], d.get('octave_count',1), norm, d.get('amplitude_modifiers', [])])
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
            if terrain and all(v.get('shift_'+a,0.0)==0.0 for a in 'xyz'):
                return register(['n0',noise_id(v['noise']),v['xz_scale'],v['y_scale']])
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
            return register(['ba']) if terrain and blend else node(1.0)
        if t == 'blend_offset':
            return register(['bo']) if terrain and blend else node(0.0)
        if t == 'spline':
            return spline(v['spline'])
        if t in ('add','sub','max','mul','div'):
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
        if terrain:
            if t == 'beardifier':
                return node(0.0)
            if t == 'blend_density':
                return register(['bd',node(v['input'])]) if blend else node(v['input'])
            if t in ('squeeze','cube','square','half_negative','quarter_negative'):
                return register([t,node(v['input'])])
            if t == 'min':
                return register(['min',node(v['left']),node(v['right'])])
            if t == 'range_choice':
                return register(['range',node(v['input']),v['min_inclusive'],v['max_exclusive'],
                                 node(v['when_in_range']),node(v['when_out_of_range'])])
            if t == 'interval_select':
                return register(['select',node(v['input']),v['thresholds'],[node(x) for x in v['functions']]])
            if t == 'upscale':
                assert all(v[k]['mode']=='interpolate_linear' for k in 'xyz'), v
                return register(['grid',node(v['input']),*[v[k]['cell_size'] for k in 'xyz']])
            if t == 'find_top_surface':
                return register(['top',node(v['density']),node(v['upper_bound']),v['lower_bound'],v['cell_height']])
            if t == 'old_blended_noise':
                return register(['old',*[v[k] for k in ('xz_scale','y_scale','xz_factor','y_factor','smear_scale_multiplier')]])
        raise ValueError(t)

    settings = {}
    for path in sorted(values):
        if path.startswith(root+'noise_settings/') and path.endswith('.json'):
            key = 'minecraft:'+path[len(root+'noise_settings/'):-5]
            d = load(path)
            fields=FIELDS+('final_density','chunk_surface_level') if terrain else FIELDS
            config=d.get('aquifers') if terrain else None
            aquifers=('barrier','fluid_level_floodedness','fluid_level_spread','lava','exclusion','surface_level')
            settings[key]=[d.get('legacy_random_source',False),*[node(d['noise_router'][f]) for f in fields],
                           *([node(config[k]) for k in aquifers] if config is not None else [])]

    if native_noise_order:
        if not (terrain and blend):
            raise ValueError('native order requires the stock blending graph')
        # The native compiler's first optimizer pass prepares caches before
        # compile(root), recursively preparing nested caches. The numeric
        # Java DAG has erased the cache wrappers, so retain the resulting
        # first-use *graph node* order from the same pinned source archive.
        # This metadata contains no permutations, seeds, amplitudes or maps
        # from any serialized native plan.
        raw_refs = {}
        def resolve(v):
            if isinstance(v, str):
                if v not in raw_refs:
                    raw_refs[v] = load(root+'density_function/'+v.split(':', 1)[1]+'.json')
                return raw_refs[v]
            return v

        def spline_children(v):
            if isinstance(v, dict):
                yield v['coordinate']
                for p in v['points']:
                    yield from spline_children(p['value'])

        def children(v):
            if not isinstance(v, dict):
                return ()
            t = v['type'].split(':',1)[1]
            if t == 'spline':
                return tuple(spline_children(v['spline']))
            if t == 'noise':
                return tuple(v.get('shift_'+a, 0.0) for a in 'xyz')
            if t == 'lerp':
                return tuple(v[k] for k in ('alpha','first','second'))
            if t in ('add','sub','mul','div','min','max'):
                return v['left'],v['right']
            if t == 'range_choice':
                return tuple(v[k] for k in ('input','when_in_range','when_out_of_range'))
            if t == 'interval_select':
                return (v['input'],*v['functions'])
            if t == 'find_top_surface':
                return v['density'],v['upper_bound']
            return (v['input'],) if 'input' in v else ()

        result = {}
        for setting in settings:
            d = load(root+'noise_settings/'+setting.split(':',1)[1]+'.json')
            roots = [d['noise_router']['final_density']]
            if 'aquifers' in d:
                roots.extend(d['aquifers'][k] for k in aquifers)
            seen,prepared,visited = set(),set(),set()
            order = []
            def compile_uncached(v):
                v = resolve(v)
                if not isinstance(v, dict):
                    return
                t = v['type'].split(':',1)[1]
                if t == 'cache':
                    return
                key = ('noise', v['noise']) if t in ('noise','shift_a','shift_b') else (
                    (t,node(v)) if t in ('old_blended_noise','end_outer_islands') else None)
                if key is not None and key not in seen:
                    seen.add(key)
                    order.append(node(v))
                for c in children(v):
                    compile_uncached(c)
            def prepare(v):
                v = resolve(v)
                if not isinstance(v, dict):
                    return
                key = json.dumps(v,sort_keys=True,separators=(',',':'))
                if key in visited:
                    return
                visited.add(key)
                if v['type'].split(':',1)[1]=='cache':
                    inner = resolve(v['input'])
                    cache = json.dumps(inner,sort_keys=True,separators=(',',':'))
                    if cache not in prepared:
                        prepared.add(cache)
                        prepare(inner)
                        compile_uncached(inner)
                else:
                    for c in children(v):
                        prepare(c)
            for v in roots:
                prepare(v)
                compile_uncached(v)
            result[setting]=order
        return result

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
    if terrain:
        # These stock noise inputs are not referenced by the built-in routers.
        for key in ('minecraft:gravel_layer', 'minecraft:packed_ice', 'minecraft:patch'):
            noise_id(key)
        # Keep existing indices; detached expressions can also name other stock noises.
        for path in sorted(values):
            if path.startswith(root + 'noise/') and path.endswith('.json'):
                noise_id('minecraft:' + path[len(root + 'noise/'):-5])
    return [settings, nodes, noise, tags]


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('bundle',type=Path)
    p.add_argument('output',type=Path)
    p.add_argument('--terrain',action='store_true',help='also compile the pinned final density and preliminary surface graphs')
    p.add_argument('--blend',action='store_true',help='retain blending markers for the experimental legacy graph')
    p.add_argument('--native-noise-order',action='store_true',help='extract first-use stock noise node order through native cache preparation')
    a = p.parse_args()
    with a.bundle.open('rb') as stream:
        if hashlib.file_digest(stream,'sha1').hexdigest()!=BUNDLE_SHA1:
            raise ValueError('incorrect 26.4.1 server bundle')
    with ZipFile(a.bundle) as outer, ZipFile(io.BytesIO(outer.read('META-INF/versions/26.4.1/server-26.4.1.jar'))) as server:
        data = compile_archive(server, a.terrain, a.blend, a.native_noise_order)
    with a.output.open('wb') as stream, gzip.GzipFile(filename='',mode='wb',fileobj=stream,mtime=0) as zipped:
        zipped.write(json.dumps(data,ensure_ascii=True,separators=(',',':')).encode('utf-8'))


if __name__=='__main__':
    main()
