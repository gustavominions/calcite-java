#!/usr/bin/env python3
"""Generate fixed stock model/one-selector facts; no Mojang asset files are copied."""
import hashlib, io, json, pathlib, sys, zipfile

OUTER_SHA = 'ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96'
INNER_SHA = '806f583879ef42ce53b9f2bc27d4af5334168e1d1a6ce39112cfa5c9421aca5f'
GROUPS = {'wolf_variant':9,'pig_variant':3,'frog_variant':3,'cow_variant':3,'chicken_variant':3,'zombie_nautilus_variant':2}

def pairs(fields):
    out={}
    for k,v in fields:
        assert k not in out, ('duplicate stock JSON field',k)
        out[k]=v
    return out

def main():
    raw=pathlib.Path(sys.argv[1]).read_bytes()
    assert len(raw)==64_187_408 and hashlib.sha256(raw).hexdigest()==OUTER_SHA, 'not pinned official bundle'
    with zipfile.ZipFile(io.BytesIO(raw)) as outer:
        inner=outer.read('META-INF/versions/26.4.1/server-26.4.1.jar')
    assert hashlib.sha256(inner).hexdigest()==INNER_SHA, 'not pinned nested bundle'
    out=[]
    with zipfile.ZipFile(io.BytesIO(inner)) as z:
        for group,count in sorted(GROUPS.items()):
            prefix='data/minecraft/'+group+'/'
            names=sorted(n for n in z.namelist() if n.startswith(prefix) and n.endswith('.json'))
            assert len(names)==count
            for ordinal,path in enumerate(names):
                ident=path[len(prefix):-5]; assert '/' not in ident
                doc=json.loads(z.read(path),object_pairs_hook=pairs)
                selector=doc['spawn_conditions'];assert len(selector)==1
                only=selector[0];priority=only['priority'];condition=only.get('condition')
                if condition is None:
                    assert set(only)=={'priority'} and priority==0
                    biome='-'
                else:
                    assert set(only)=={'condition','priority'} and priority==1
                    assert set(condition)=={'type','biomes'} and condition['type']=='minecraft:biome'
                    biome=condition['biomes'];assert isinstance(biome,str) and (biome.startswith('minecraft:') or biome.startswith('#minecraft:'))
                out.append('\t'.join((group,'minecraft:'+ident,str(ordinal),doc.get('model','normal'),biome)))
    pathlib.Path(sys.argv[2]).write_text('\n'.join(out)+'\n',encoding='utf-8')

if __name__=='__main__':main()
