#!/usr/bin/env python3
"""Authored ordinary stock dimension holder and filtered identity cases."""
import json
import sys
from pathlib import Path

root=Path(sys.argv[1])
def filter_path(path):
    return {'pack.mcmeta':{'filter':{'block':[{'namespace':'minecraft','path':path}]}}}
def dimension(infiniburn, end=False):
    return {'has_skylight':True,'has_ceiling':not end,'has_ender_dragon_fight':end,
            'coordinate_scale':1,'min_y':0 if end else -64,'height':256 if end else 384,
            'logical_height':256 if end else 384,'infiniburn':infiniburn,'ambient_light':0.25 if end else 0,
            'monster_spawn_light_level':15 if end else 0,'monster_spawn_block_light_limit':0,
            'skybox':'end' if end else 'overworld','has_fixed_time':end,
            'default_clock':'minecraft:the_end' if end else 'minecraft:overworld',
            'timelines':'#minecraft:in_end' if end else '#minecraft:in_overworld'}
caves='dimension_type/overworld_caves.json'
end='dimension_type/the_end.json'
burn='tags/block/infiniburn_end.json'
cases={
    'stock':{},
    'remove_caves':filter_path(caves),
    'replace_caves':filter_path(caves)|{'data/minecraft/'+caves:dimension('#minecraft:infiniburn_overworld')},
    'filter_burn':filter_path(burn),
    'invalid_burn':{'data/minecraft/'+burn:{'replace':True,'values':['fixture:no_such_block']}},
    'repair_burn':filter_path(burn)|{'data/minecraft/'+burn:{'values':['minecraft:bedrock']}},
    'empty_burn':{'data/minecraft/'+burn:{'replace':True,'values':[]}},
    'replace_end':filter_path(burn)|{'data/minecraft/'+end:dimension('minecraft:bedrock',True)},
}
for case,rows in cases.items():
    meta={'pack':{'description':'local retained dimension fixture','min_format':129,'max_format':129}}
    meta.update(rows.get('pack.mcmeta',{}))
    for path,data in (rows|{'pack.mcmeta':meta}).items():
        raw=json.dumps(data,separators=(',',':')).encode()
        p=root/case/path
        p.parent.mkdir(parents=True,exist_ok=True);p.write_bytes(raw)
        print('file',case,path,raw.hex(),sep='\t')
    (root/case/'data').mkdir(parents=True,exist_ok=True)
