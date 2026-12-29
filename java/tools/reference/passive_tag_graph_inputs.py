#!/usr/bin/env python3
"""Author local changes to existing passive synchronized tags only."""
import json
import sys
from pathlib import Path

root = Path(sys.argv[1])
def tag(group,name):
    return f'data/minecraft/tags/{group}/{name}.json'
def members(*values,replace=False):
    return {'values':list(values),'replace':replace}
reg = tag('instrument','regular_goat_horns')
scream = tag('instrument','screaming_goat_horns')
universal = tag('timeline','universal')
cases = {
    'stock': ({},{}),
    'instrument_replace': ({reg:members('minecraft:feel_goat_horn',replace=True)},{}),
    'instrument_layers': ({scream:members('minecraft:yearn_goat_horn',replace=True)},
                          {reg:members('minecraft:ponder_goat_horn','minecraft:feel_goat_horn',replace=True)}),
    'timeline_replace': ({universal:members('minecraft:moon',replace=True)},{}),
    'timeline_append': ({universal:members('minecraft:early_game','minecraft:day')},{}),
    'timeline_empty': ({universal:members(replace=True)},{}),
    'timeline_layer_repair': ({universal:members(replace=True)},
                              {universal:members('minecraft:day','minecraft:moon',replace=True)}),
    'instrument_filter': ({},{'pack.mcmeta':{'filter':{'block':[{'namespace':'minecraft','path':'tags/instrument/regular_goat_horns.json'}]}},
                              reg:members('minecraft:seek_goat_horn')}),
    'instrument_optional_parent': ({},{'pack.mcmeta':{'filter':{'block':[{'namespace':'minecraft','path':'tags/instrument/screaming_goat_horns.json'}]}}}),
    'timeline_missing': ({},{'pack.mcmeta':{'filter':{'block':[{'namespace':'minecraft','path':'tags/timeline/universal.json'}]}}}),
    'instrument_missing': ({},{'pack.mcmeta':{'filter':{'block':[{'namespace':'minecraft','path':'tags/instrument/regular_goat_horns.json'}]}}}),
}
for name,(lower,upper) in cases.items():
    for layer,rows in [('lower',lower),('upper',upper)]:
        metadata={'pack':{'description':'local passive tag graph','min_format':129,'max_format':129}}
        metadata.update(rows.get('pack.mcmeta',{}))
        files=rows|{'pack.mcmeta':metadata}
        (root/name/layer/'data').mkdir(parents=True,exist_ok=True)
        for key,data in files.items():
            raw=json.dumps(data,separators=(',',':')).encode()
            path=root/name/layer/key
            path.parent.mkdir(parents=True,exist_ok=True);path.write_bytes(raw)
            print('file',name,layer+'/'+key,raw.hex(),sep='\t')
