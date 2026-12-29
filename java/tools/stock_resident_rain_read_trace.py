"""Native ordinary Body.in_rain tail with current ChunkReads and Level.rains_on.
Usage: python stock_resident_rain_read_trace.py UPSTREAM CALX WORK
The Java integration fixture supplies the actual held terrain/climate.
This cut isolates the source read suffix: all five input columns are held,
and the clear body prefix has the listed FULL slots, oldest first.
"""

import hashlib
import pathlib
import subprocess
import sys

src=pathlib.Path(sys.argv[1]).resolve()/'src'
work=pathlib.Path(sys.argv[3]).resolve()
(work/'src/world').mkdir(parents=True,exist_ok=True)
(work/'calx.toml').write_text('[package]\nname="resident_rain_reads"\nversion="0.1.0"\n')
for name, digest in {
    'world/body.calx':'c8fa131fb9706a16ba07f4daa59a598940a16659c60b8d9724f4fa6f64106be2',
    'world/chunk_reads.calx':'f48bdf86bd44a3a8ce156f6665c03c99effa11cdbb8dd0288163996a90ee6acb',
    'server/level.calx':'f1cd54a25c2978bafdefbcb638e5954f946d61ed2b3141df5188174f5cf8be26',
}.items():
    if hashlib.sha256((src/name).read_bytes()).hexdigest()!=digest:
        raise ValueError("unexpected pinned native source: "+name)
raw=(src/'world/body.calx').read_text()
start=raw.index('    pub fn in_rain<B: Rain>(self, blocks: B) -> bool {')
body=raw[start:raw.index('\n    ///',start)]
start=raw.index('    pub fn block(self) -> (i32, i32, i32) {')
block=raw[start:raw.index('\n    ///',start)]
level=(src/'server/level.calx').read_text()
start=level.index('    fn rains_on(self, x: i32, y: i32, z: i32) -> bool {')
rains=level[start:level.index('\n    // `precipitationAt`',start)]
(work/'src/world/chunk_reads.calx').write_text((src/'world/chunk_reads.calx').read_text())
code='''module probe
import world.chunk_reads.{ChunkReads,READ_FULL,READ_BIOMES}
fn pack_chunk(x:i32,z:i32)->i64 {return i64.wrap(u64(u32.wrap(x)) | (u64(u32.wrap(z)) << 32))}
interface Rain {
 fn rains_at_all(self)->bool
 fn rains_on(self,x:i32,y:i32,z:i32)->bool
}
struct Body{x:f64,y:f64,z:f64,height:f32}
impl Body{
'''+block+body+'''
}
struct Climate{snow:bool}
impl Climate{
 fn rains(self,_biome:i32,_x:i32,_y:i32,_z:i32,_sea:i32)->bool{return not self.snow}
}
struct ClimateRef{value:Climate,marker:String=String()}
struct Ctx{sea:i32=63}
struct Env{ctx:Ctx}
struct EnvRef{value:Env,marker:String=String()}
struct Place{raining:bool}
struct Level{
 place:Place,cache:ChunkReads,shelter:bool,climate:ClimateRef?,env:EnvRef?
}
impl Level{
 fn light_at(self,_sky:bool,_x:i32,_y:i32,_z:i32)->i32{return if self.shelter {0} else {15}}
 fn rain_top(self,x:i32,z:i32)->i32{
  _=self.cache.get(pack_chunk(x>>4,z>>4),READ_FULL,true,true)
  return 64
 }
 fn biome_at(self,x:i32,_y:i32,z:i32)->i32{
  _=self.cache.get(pack_chunk(x>>4,z>>4),READ_BIOMES,true,false)
  return 1
 }
}
impl Rain for Level{
 fn rains_at_all(self)->bool{return self.place.raining}
'''+rains+'''
}
pub fn main(){
 for seam in [false,true]{
  for mode in 0..4{
   let cache=ChunkReads.new()
   if seam{
    for cz in [0,1]{for cx in [0,1]{_=cache.get(pack_chunk(cx,cz),READ_FULL,true,false)}}
   }else{_=cache.get(0,READ_FULL,true,false)}
   let level=Level{place:Place{raining:mode!=0},cache:cache,shelter:mode==3,
    climate:some(ClimateRef{value:Climate{snow:mode==2}}),env:some(EnvRef{value:Env{ctx:Ctx{}}})}
   let body=Body{x:if seam {15.7} else {8.5},y:75.0,z:if seam {15.7} else {8.5},height:1.4f32}
   let rained=body.in_rain(level)
   print("{seam} {mode} {rained} {level.cache.pending()}")
   for i in 0usize..4usize{if let (k,status)=level.cache.slot(i){print(" {k}:{status}")}}
   println("")
  }
 }
}
'''
(work/'src/probe.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
