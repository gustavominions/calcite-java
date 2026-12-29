#!/usr/bin/env python3
"""Generate only authored local stock fixture files; no network or plugin execution."""
import json
from pathlib import Path
import sys
out = Path(sys.argv[1])
def tag(*values):
    return {'values':list(values)}
optional = {'id':'#fixture:absent','required':False}
base_dim = {'has_skylight':True,'has_ceiling':True,'has_ender_dragon_fight':False,'coordinate_scale':1,
            'min_y':-64,'height':384,'logical_height':384,'infiniburn':'minecraft:bedrock',
            'ambient_light':0,'monster_spawn_light_level':0,'monster_spawn_block_light_limit':0,
            'default_clock':'minecraft:overworld','timelines':'#fixture:active'}
cases = {
    'valid': ({'infiniburn':'#fixture:burn'}, {'timeline/active':tag('#fixture:nested','fixture:visual'),
                'timeline/nested':tag('minecraft:day'),'block/burn':tag('minecraft:bedrock')}),
    'optional': ({},{'timeline/active':tag(optional,'fixture:visual')}),
    'empty': ({},{'timeline/active':tag(optional)}),
    'missing_tag': ({},{'timeline/active':tag('#fixture:absent')}),
    'self': ({},{'timeline/active':tag('#fixture:active')}),
    'absent': ({},{}),
    'missing_value': ({'timelines':'fixture:absent'},{}),
    'missing_clock': ({'timelines':'fixture:visual','default_clock':'fixture:absent'},{}),
    'bad_block': ({'timelines':'fixture:visual','infiniburn':'#fixture:burn'},{'block/burn':tag('#fixture:absent')}),
    'filtered': ({'timelines':'#minecraft:universal'},{}),
    'bad_cat': ({'timelines':'fixture:visual'},{'worldgen/biome/absent':tag('#fixture:other_absent')}),
}
for name,(dim,tags) in cases.items():
    meta={'pack':{'description':'local freeze fixture','min_format':129,'max_format':129}}
    if name=='filtered':meta['filter']={'block':[{'namespace':'minecraft','path':'tags/timeline/universal.json'}]}
    files={'pack.mcmeta':meta,'data/fixture/dimension_type/preview.json':base_dim|dim,
           'data/fixture/timeline/visual.json':{'clock':'minecraft:overworld','period_ticks':100}}
    for n,t in tags.items():files['data/fixture/tags/'+n+'.json']=t
    if name=='bad_cat':
        files['data/minecraft/cat_variant/tabby.json']={
            'asset_id':'minecraft:entity/cat/tabby','baby_asset_id':'minecraft:entity/cat/baby_tabby',
            'spawn_conditions':[{'condition':{'type':'minecraft:biome','biomes':'#fixture:absent'},'priority':1}]}
    for key,data in files.items():
        raw=json.dumps(data,separators=(',',':')).encode()
        path=out/name/key
        path.parent.mkdir(parents=True,exist_ok=True);path.write_bytes(raw)
        print('file',name,key,raw.hex(),sep='\t')
