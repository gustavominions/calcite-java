#!/usr/bin/env bash
# Native class table plus authenticated stock tag expansion witness.
# usage: bash reproduce-stock-vegetation-support.sh <native checkout> <compiler> <server bundle>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2"); bundle=$(realpath "$3")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
for file in world/block_facts worldgen/shapes worldgen/survive registry/builtin; do
    git -C "$repo" show "$revision:src/$file.calx" > "$work/${file##*/}.calx"
done
python3 - "$work" <<'PY'
import re,sys
from pathlib import Path
p=Path(sys.argv[1]); f=(p/'block_facts.calx').read_text(); b=(p/'builtin.calx').read_text()
def fn(name): return re.search(r'^pub fn '+name+r'\b.*?\n\}',f,re.M|re.S).group()
names=re.search(r'^        5 => (\[.*\]),$',b,re.M).group(1)
s=(p/'survive.calx').read_text(); sh=(p/'shapes.calx').read_text()
assert 'if kind == SHAPE_SURVIVE_OR_AIR {\n        if not try can_survive(e, r, state, x, y, z) {' in sh
assert 'if kind == SURVIVE_VEGETATION {\n        return try may_place_on(e, r, state, x, y - 1, z)' in s
for group,tag in [('VEGETATION','vegetation'),('DRY_VEGETATION','dry_vegetation'),('AZALEA','azalea'),('WITHER_ROSE','wither_rose'),('NETHER_SPROUTS','nether_sprouts')]:
    assert 'if kind == PLACE_ON_'+group+' {\n        return f.in_supports_'+tag+'(below)' in s
for name in ['warped_fungus','crimson_fungus','warped_roots','crimson_roots']:
    assert 'if name == "minecraft:'+name+'" {\n        return some("minecraft:supports_'+name+'")' in s
src='module vegetation_support_fixture\n'+'\n'.join(fn(name) for name in ['class_names','shape_classes','survive_classes','place_on_classes'])
src+='\nfn blocks()->List<String>{return '+names+'}\n'
src+='''
pub fn main(){
    let names=class_names()
    let entries=blocks()
    let shape=shape_classes()
    let survive=survive_classes()
    let place=place_on_classes()
    for i in 0..entries.len(){
        if names[usize(shape[i])]=="VegetationBlock" and names[usize(survive[i])]=="VegetationBlock" {
            let owner=names[usize(place[i])].copy()
            if owner=="VegetationBlock" or owner=="DryVegetationBlock" or owner=="WitherRoseBlock" or owner=="AzaleaBlock" or owner=="NetherSproutsBlock" or owner=="NetherFungusBlock" or owner=="NetherRootsBlock" {
                println("{entries[i]}|{owner}")
            }
        }
    }
}
'''
(p/'src/vegetation_support_fixture.calx').write_text(src)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/vegetation_support_fixture.calx -o fixture >&2
./fixture > native_classes.tsv
python3 - "$bundle" <<'PY'
import io,json,sys,zipfile
with zipfile.ZipFile(sys.argv[1]) as outer:
    name=[n for n in outer.namelist() if n.startswith('META-INF/versions/') and n.endswith('.jar')][0]
    with zipfile.ZipFile(io.BytesIO(outer.read(name))) as jar:
        def tag(t):
            data=json.loads(jar.read('data/minecraft/tags/block/'+t+'.json'))['values']
            out=set()
            for v in data:
                assert isinstance(v,str) and v.split(':')[0] in ('minecraft','#minecraft')
                if v.startswith('#'):out.update(tag(v.split(':')[-1]))
                else:out.add(v)
            return out
        tags={'VegetationBlock':'vegetation','DryVegetationBlock':'dry_vegetation','WitherRoseBlock':'wither_rose','AzaleaBlock':'azalea','NetherSproutsBlock':'nether_sprouts'}
        pairs=[]
        for row in open('native_classes.tsv'):
            plant,group=row.rstrip('\n').split('|')
            for soil in tag('supports_'+tags.get(group,plant)):
                pairs.append('minecraft:'+plant+'|'+soil)
        for row in sorted(pairs):print(row)
PY
