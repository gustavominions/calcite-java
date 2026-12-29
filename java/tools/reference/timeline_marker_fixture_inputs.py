#!/usr/bin/env python3
"""Generate authored selected local timeline fixtures; no network or plugin code."""
import json
from pathlib import Path
import sys

out = Path(sys.argv[1])
def timeline(markers,clock='minecraft:overworld'):
    return {'clock':clock,'period_ticks':100,'time_markers':markers}
def visible(n):
    return {'ticks':n,'show_in_commands':True}
def file_id(name):
    ns,path = name.split(':')
    return f'data/{ns}/timeline/{path}.json'
a = 'fixture:visual_a'
b = 'fixture:visual_b'
phase = 'fixture:phase'
cases = {
 'distinct_clock': ({a:timeline({phase:0}),b:timeline({phase:visible(1)},'minecraft:the_end')},{}),
 'distinct_marker': ({a:timeline({'fixture:first':0}),b:timeline({'fixture:second':visible(1)})},{}),
 'winner': ({a:timeline({phase:0}),b:timeline({phase:visible(1)})},{b:timeline({'fixture:second':2})}),
 'stock_other_clock': ({'fixture:zz_visual':timeline({'minecraft:day':visible(1)},'minecraft:the_end')},{}),
 'same_clock': ({a:timeline({'phase':0}),b:timeline({'minecraft:phase':visible(0)})},{}),
 'stock': ({'fixture:zz_visual':timeline({'minecraft:day':visible(1)})},{}),
 'stock_early': ({'fixture:aaa':timeline({'minecraft:day':1})},{}),
 'multiple': ({a:timeline({'fixture:b':1,'fixture:a':2}),b:timeline({'fixture:a':visible(3),'fixture:b':4}),
               'fixture:visual_c':timeline({'fixture:b':5})},{}),
 'same_path_namespace': ({'alpha:visual':timeline({phase:1}),'zeta:visual':timeline({phase:2})},{}),
 'replacement_conflict': ({a:timeline({phase:0}),b:timeline({'fixture:second':1})},{b:timeline({phase:2})}),
}
for name,(lower,upper) in cases.items():
    for layer,rows in [('lower',lower),('upper',upper)]:
        meta={'pack':{'description':'local timeline marker fixture','min_format':129,'max_format':129}}
        files={'pack.mcmeta':meta}|{file_id(n):data for n,data in rows.items()}
        (out/name/layer/'data').mkdir(parents=True,exist_ok=True)
        for key,data in files.items():
            raw=json.dumps(data,separators=(',',':')).encode()
            path=out/name/layer/key
            path.parent.mkdir(parents=True,exist_ok=True);path.write_bytes(raw)
            print('file',name,layer+'/'+key,raw.hex(),sep='\t')
