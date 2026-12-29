#!/usr/bin/env python3
"""Only authored local selected tag layers, including malformed declarations."""
import json
import sys
from pathlib import Path
root=Path(sys.argv[1])
def tag(name):
    return f'data/fixture/tags/timeline/{name}.json'
def decl(*values,replace=False):
    return json.dumps({'values':list(values),'replace':replace},separators=(',',':'))
meta={'pack':{'description':'selected tag preparation','min_format':129,'max_format':129}}
high=meta|{'filter':{'block':[{'namespace':'^fixture$','path':'^tags/timeline/hidden.json$'}]}}
rows={
 'a/pack.mcmeta':json.dumps(meta,separators=(',',':')),
 'z/pack.mcmeta':json.dumps(high,separators=(',',':')),
 'a/'+tag('parent'):decl('fixture:a','fixture:b','#fixture:leaf'),
 'a/'+tag('leaf'):decl('fixture:c'),
 'a/'+tag('hidden'):decl('fixture:c'),
 'a/'+tag('recovered'):'{',
 'z/'+tag('parent'):'{"values":true}',
 'z/'+tag('leaf'):decl('fixture:b',replace=True),
 'z/'+tag('absent'):'{',
 'z/'+tag('empty'):decl(),
 'z/'+tag('shape'):'{"foo":1}',
 'z/'+tag('optional'):decl({'id':'fixture:missing','required':False},'fixture:a'),
 'z/'+tag('recovered'):decl('fixture:c'),
 'stock/'+tag('parent'):decl('fixture:c'),
 'stock/'+tag('hidden'):decl('fixture:a'),
 'stock/'+tag('from_stock'):decl('fixture:b'),
}
refreshed={k:v for k,v in rows.items()}
refreshed['z/'+tag('leaf')]=decl('fixture:c',replace=True)
for mode,files in [('initial',rows),('refresh',refreshed)]:
    for name,content in files.items():
        raw=content.encode();path=root/mode/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_bytes(raw)
        if mode=='initial' or name=='z/'+tag('leaf'):
            print('file',mode,name,raw.hex(),sep='\t')
    (root/mode/'vanilla'/'data').mkdir(parents=True,exist_ok=True)
