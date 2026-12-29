#!/usr/bin/env python3
"""Author two ordinary packs with path-prefix boundaries and selected overlays."""
import json
import sys
from pathlib import Path
root=Path(sys.argv[1])
def meta(overlays=(),block=()):
    m={'pack':{'description':'native prefix range','min_format':129,'max_format':129}}
    if overlays:m['overlays']={'entries':[{'min_format':v,'max_format':v,'directory':n} for n,v in overlays]}
    if block:m['filter']={'block':list(block)}
    return json.dumps(m,separators=(',',':'))
rows={
 'a/pack.mcmeta':meta((('first',129),('old',128),('last',129))),
 'z/pack.mcmeta':meta((('overlay',129),),( {'namespace':'^blocked$','path':'^different$'}, {'namespace':'^never$','path':'^tags/timeline/a.json$'})),
 'a/data/x/recipe.json':'boundary',
 'a/data/x/recipe/a.json':'base-a',
 'a/data/y/recipe/a.json':'base-y',
 'a/data/x/recipe/a.json.mcmeta':'sidecar',
 'a/data/x/recipe/nested/b.json':'nested-b',
 'a/data/x/recipe/nested/c.txt':'nested-c',
 'a/data/x/recipe0/not.json':'outside',
 'a/data/x/recipes/not.json':'outside',
 'a/data/x/z/last.json':'last-group',
 'a/data/blocked/tags/timeline/a.json':'{"values":["minecraft:day"]}',
 'a/data/allowed/tags/timeline/a.json':'{"values":["minecraft:moon"]}',
 'a/data/x/tags/timeline/a.json':'{"values":["minecraft:day"]}',
 'a/data/x/tags/timeline/other.json':'{"values":["minecraft:early_game"]}',
 'a/first/data/x/recipe/a.json':'first-a',
 'a/last/data/x/recipe/a.json':'last-a',
 'a/old/data/x/recipe/a.json':'old-a',
 'a/first/data/x/recipe/c.json':'overlay-only',
 'a/last/data/x/tags/timeline/a.json':'{"values":["minecraft:moon"],"replace":true}',
 'z/data/x/recipe/a.json':'higher-a',
 'z/overlay/data/x/recipe/a.json':'higher-overlay-a',
 'z/data/z/recipe/a.json':'higher-z',
 'z/data/blocked/tags/timeline/a.json':'{"values":["minecraft:early_game"]}',
 'z/data/x/tags/timeline/other.json':'{"values":["minecraft:moon"]}',
 'z/data/zz/nothing/last.json':'last-file',
}
for name,content in rows.items():
    raw=content.encode();p=root/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_bytes(raw)
    print('file',name,raw.hex(),sep='\t')
(root/'vanilla'/'data').mkdir(parents=True,exist_ok=True)
