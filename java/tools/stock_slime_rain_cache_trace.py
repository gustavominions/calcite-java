"""Native shared-status rain cache witness, with all fixture columns held.
Usage: python stock_slime_rain_cache_trace.py UPSTREAM CALX WORK"""
import pathlib, subprocess, sys
src=pathlib.Path(sys.argv[1]).resolve()/'src'
work=pathlib.Path(sys.argv[3]).resolve()
(work/'src/world').mkdir(parents=True,exist_ok=True)
(work/'calx.toml').write_text('[package]\nname="slime_rain_witness"\nversion="0.1.0"\n')
native=(src/'server/level.calx').read_text()
start=native.index('    fn ask_rain(self, x: i32, y: i32, z: i32, top: i32) {')
end=native.index('\n    fn rains_on(',start)
ask=native[start:end]
(work/'src/world/chunk_reads.calx').write_text((src/'world/chunk_reads.calx').read_text())
code='''module probe
import world.chunk_reads.{ChunkReads,READ_FULL,READ_BIOMES}
fn pack_chunk(x:i32,z:i32)->i64 {return i64.wrap(u64(u32.wrap(x)) | (u64(u32.wrap(z)) << 32))}
struct Place { raining:bool=true }
struct Level {
 pub place:Place, pub cache:ChunkReads, pub snow:bool=false
}
impl Level {
 fn read_cache_hit(self,key:i64,status:i64,load:bool)->bool {return self.cache.hit(key,status,load)}
 fn rains_on(self,x:i32,_y:i32,z:i32)->bool {
   let key=pack_chunk(x>>4,z>>4)
   _=self.cache.get(key,READ_FULL,true,true)
   _=self.cache.get(key,READ_BIOMES,false,false)
   return not self.snow
 }
'''+ask+'''
}
fn show(cache:ChunkReads,n:i32){
  print("{n} {cache.pending()}")
  for i in 0usize..4usize {
    if let (key,status)=cache.slot(i){ print(" {key}:{status}") }
  }
  println("")
}
pub fn main(){
 let cache=ChunkReads.new()
 for key in 0i64..4i64{_=cache.get(key,READ_FULL,true,false)}
 show(cache,0)
 var warm=Level {place:Place {},cache:cache}
 warm.ask_rain(8,64,8,66);show(warm.cache,1)
 warm.ask_rain(8,64,8,66);show(warm.cache,2)
 warm.ask_rain(8,64,8,66);show(warm.cache,3)
 warm.snow=true
 warm.ask_rain(24,64,8,66);show(warm.cache,4)
 warm.place.raining=false
 warm.ask_rain(40,64,8,66);show(warm.cache,5)
}
'''
(work/'src/probe.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
