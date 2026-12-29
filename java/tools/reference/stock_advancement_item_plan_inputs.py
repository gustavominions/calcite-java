#!/usr/bin/env python3
"""Select only the already-admitted simple predicates in actual stock definitions."""
import io
import json
import sys
import zipfile

bundle=sys.argv[1]
def predicates(trigger,conditions):
    if not isinstance(conditions,dict):return
    if trigger=='minecraft:inventory_changed' and isinstance(conditions.get('items'),list):
        for i,p in enumerate(conditions['items']):yield f'inventory{i}',p
    elif trigger=='minecraft:consume_item':
        yield 'consume',conditions.get('item')
    elif trigger=='minecraft:location':
        player=conditions.get('player')
        if isinstance(player,list) and len(player)==1:player=player[0]
        entity=player.get('predicate') if isinstance(player,dict) else None
        equip=entity.get('minecraft:equipment') if isinstance(entity,dict) else None
        if isinstance(equip,dict):yield 'feet',equip.get('feet')
def supported(p):
    if not isinstance(p,dict) or not p.keys() <= {'items','count'}:return False
    names=p.get('items')
    if names is not None and not isinstance(names,str) and not (isinstance(names,list) and all(isinstance(n,str) for n in names)):return False
    count=p.get('count')
    return count is None or type(count) is int or (isinstance(count,dict) and count.keys() <= {'min','max'}
            and all(type(n) is int for n in count.values()))
rows=[]
prefix='data/minecraft/advancement/'
with zipfile.ZipFile(bundle) as outer:
    with zipfile.ZipFile(io.BytesIO(outer.read('META-INF/versions/26.4.1/server-26.4.1.jar'))) as jar:
        for name in jar.namelist():
            if not name.startswith(prefix) or not name.endswith('.json'):continue
            doc=json.loads(jar.read(name));criteria=doc['criteria']
            required=set(n for g in doc.get('requirements',[[k] for k in criteria]) for n in g)
            for key,c in criteria.items():
                if key not in required:continue
                for lane,p in predicates(c['trigger'],c.get('conditions',{})):
                    if supported(p):
                        rows.append(('minecraft:'+name[len(prefix):-5]+'|'+key+'|'+lane,json.dumps(p,separators=(',',':'))))
for key,p in sorted(rows):print(key,p,sep='\t')
