#!/usr/bin/env bash
# Native source extraction for SavedLight.taken_from -> ChunkData.add_light.
# The fixture deliberately contains only the fields these methods touch.
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
python3 - "$repo" "$work" "${3:-}" <<'PY'
import hashlib, re, sys
from pathlib import Path
repo,work=map(Path,sys.argv[1:3])
fallback=sys.argv[3]=="fallback"
def pinned(path,sha):
    raw=(repo/path).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=sha:
        raise ValueError("source not pinned: "+path)
    return raw.decode()
region=pinned('src/worldgen/region.calx','0d284497262a3dbc69fe418b364e14d191326ba7607a1a759f0ac522e994657b')
storage=pinned('src/storage/chunk.calx','84d15cd7b90eead3823974480571bfd9102569bc5c8ef062b07bae92f728775a')
gen=pinned('src/worldgen/generator.calx','0daebc74525b71ae7d4388ec07633a52607d7d97ad6f9115464ac81ccc20164a')
assert 'let light = SavedLight.taken_from(mut before.sections, p.made.filled.min_y >> 4, usize.wrap(p.made.filled.height) / 16)' in gen
assert 'if let l = light { some(Shared(l)) } else { p.made.saved_light.copy() }' in gen
assert 'c.saved_light = some(Shared(kept))' in region
assert 'if let data = self.chunks[c].light {' in region
assert 'if bytes.len() != 2048' in storage
def method(text,name):
    return re.search(r'^    pub fn '+name+r'\b.*?\n    \}',text,re.M|re.S).group(0)
def free(text,name):
    return re.search(r'^fn '+name+r'\b.*?\n\}',text,re.M|re.S).group(0)
saved=re.search(r'^pub struct SavedLight \{.*?\n\}\n\nimpl SavedLight \{.*?\n\}',region,re.M|re.S).group(0)
source='''module marked_late_light_fixture
extern "C" fn memcpy(to: *u8, from: *const u8, n: usize) -> *u8
pub struct SectionData {
    y:i32,
    blocks:List<u8>?=none,
    biomes:List<u8>?=none,
    block_light:List<i8>?=none,
    sky_light:List<i8>?=none,
    broken:List<u8>?=none
}
pub struct ChunkData { min_section:i32, sections:List<SectionData> }
impl ChunkData {
'''+method(storage,'add_light')+'\n}\n'+saved+'\n'+free(region,'light_bytes')+'\n'+free(storage,'signed_layer')+'''
fn fixture_bytes(salt:i32)->List<i8>{
    var bytes=List<i8>()
    for i in 0..2048 { bytes.push(i8.wrap(i*29+salt)) }
    return bytes
}
fn hash(layer:List<i8>?)->String{
    let bytes=layer else return String("absent")
    var h:u64=14695981039346656037u64
    for b in bytes { h=(h^u64(u8.wrap(b))).wrapping_mul(1099511628211u64) }
    return "{bytes.len()}:{h}"
}
pub fn main(){
    var latest=List<SectionData>()
    latest.push(SectionData{y:-5,block_light:some(fixture_bytes(17))})
    for y in -4..20 {
        var section=SectionData{y:y,blocks:some([1u8]),biomes:some([2u8])}
        if y==0 { section.sky_light=some(fixture_bytes(29));section.block_light=some(fixture_bytes(55)) }
        if y==2 { section.block_light=some([0i8;2048]) }
        latest.push(section)
    }
    latest.push(SectionData{y:20,sky_light:some(fixture_bytes(101))})
    let kept=SavedLight.taken_from(mut latest,-4,24)!
    var new=ChunkData{min_section:-4,sections:[]}
    for y in -4..20 {new.sections.push(SectionData{y:y,blocks:some([3u8]),biomes:some([4u8])})}
    kept.add_to(mut new)
    assert(new.sections.len()==26)
    for s in new.sections {
        if s.block_light!=none or s.sky_light!=none {
            println("{s.y}|{hash(s.block_light)}|{hash(s.sky_light)}")
        }
        if s.y>=-4 and s.y<=19 { assert(s.blocks==some([3u8]) and s.biomes==some([4u8])) }
        else {assert(s.blocks==none and s.biomes==none)}
    }
}
'''
if fallback:
    selector=re.search(r'^    let kept: Shared<SavedLight>\? = if let l = light .*$',gen,re.M).group(0)
    source=source.rstrip()
    source=source[:source.rfind("}")]+'''    fixture_fallback(kept.copy())
}
struct FixtureMade { saved_light:Shared<SavedLight>? }
struct FixtureParked { made:FixtureMade }
fn fixture_latest(p:FixtureParked,latest:List<SectionData>)->Shared<SavedLight>?{
    var sections=latest.copy()
    let light=SavedLight.taken_from(mut sections,-4,24)
'''+selector+'''
    return kept
}
fn fixture_fallback(old:SavedLight){
    let p=FixtureParked{made:FixtureMade{saved_light:some(Shared(old.copy()))}}
    for some_latest in [false,true] {
        var current=List<SectionData>()
        var made=ChunkData{min_section:-4,sections:[]}
        for y in -4..20 {
            var section=SectionData{y:y,blocks:some([1u8]),biomes:some([2u8])}
            if some_latest and y==1 { section.block_light=some([0i8;2048]) }
            current.push(section)
            made.sections.push(SectionData{y:y,blocks:some([3u8]),biomes:some([4u8])})
        }
        let chosen=fixture_latest(p,current)!
        chosen.value.add_to(mut made)
        println(if some_latest {String("latest explicit zero")} else {String("fallback prior")})
        for s in made.sections {
            if s.block_light!=none or s.sky_light!=none {
                println("{s.y}|{hash(s.block_light)}|{hash(s.sky_light)}")
            }
        }
        assert(made.sections.len()==(if some_latest {24usize} else {26usize}))
    }
}
'''
(work/'src/marked_late_light_fixture.calx').write_text(source)
PY
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
(cd "$work"; "$compiler" build src/marked_late_light_fixture.calx -o fixture; ./fixture)
