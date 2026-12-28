"""Native FULL/BIOMES cache witness for the #1785 loose-item rainy air tail.
Usage: python stock_item_rain_read_trace.py UPSTREAM CALX WORK"""
import pathlib,subprocess,sys
src=pathlib.Path(sys.argv[1]).resolve()/'src';work=pathlib.Path(sys.argv[3]).resolve()
(work/'src/world').mkdir(parents=True,exist_ok=True)
(work/'calx.toml').write_text('[package]\nname="item_rain_reads"\nversion="0.1.0"\n')
(work/'src/world/chunk_reads.calx').write_text((src/'world/chunk_reads.calx').read_text())
raw=(src/'server/level.calx').read_text()
start=raw.index('    fn ask_rain(self, x: i32, y: i32, z: i32, top: i32) {')
end=raw.index('\n    fn rains_on(',start)
ask=raw[start:end]
code='''module probe
import world.chunk_reads.{ChunkReads,READ_FULL,READ_BIOMES}
fn pack_chunk(x:i32,z:i32)->i64 {return i64.wrap(u64(u32.wrap(x)) | (u64(u32.wrap(z)) << 32))}
struct Place{raining:bool=true}
struct Level{pub place:Place,pub cache:ChunkReads}
impl Level{
 fn read_cache_hit(self,key:i64,status:i64,load:bool)->bool{return self.cache.hit(key,status,load)}
 fn rains_on(self,x:i32,_y:i32,z:i32)->bool{
  let k=pack_chunk(x>>4,z>>4)
  _=self.cache.get(k,READ_FULL,true,true)
  _=self.cache.get(k,READ_BIOMES,false,false)
  return true
 }
'''+ask+'''
}
fn show(cache:ChunkReads,phase:i32){
 print("{phase} {cache.pending()}")
 for i in 0usize..4usize {if let (k,status)=cache.slot(i){print(" {k}:{status}")}}
 println("")
}
pub fn main(){
 let cache=ChunkReads.new()
 // An already-held four-column look_along, newest first 0,0.
 for cz in [1,0] {for cx in [1,0] {_=cache.get(pack_chunk(cx,cz),READ_FULL,true,false)}}
 let level=Level{place:Place{},cache:cache}
 show(level.cache,0)
 // Body first asks the endpoint rain.
 level.ask_rain(15,79,15,80);show(level.cache,1)
 // Actual source fluids_seen_in after merge, cz then cx. Dry held
 // columns are peeked, never loaded. All four are in the inner span.
 for cz in [0,1]{for cx in [0,1]{_=level.cache.get(pack_chunk(cx,cz),READ_FULL,true,false)}}
 show(level.cache,2)
 // Grounded interior cell, three rest turns and each fourth support
 // reread: FULL look then endpoint rain then the held fluid peek.
 level.cache.clear()
 _=level.cache.get(0,READ_FULL,true,false)
 level.ask_rain(8,64,8,64)
 _=level.cache.get(0,READ_FULL,true,false)
 show(level.cache,3)
 level.cache.clear()
 _=level.cache.get(0,READ_FULL,true,false)
 level.ask_rain(8,64,8,64)
 _=level.cache.get(0,READ_FULL,true,true) // friction on fourth moving turn
 _=level.cache.get(0,READ_FULL,true,false)
 show(level.cache,4)
 // Ordinary dry-air first turn: the entry fluid peeks put all four
 // held keys in the cache. Its proven all-air noCollision/swept
 // geometry, speed and inside reads are FULL hits before rain.
 level.cache.clear()
 for cz in [0,1]{for cx in [0,1]{_=level.cache.get(pack_chunk(cx,cz),READ_FULL,true,false)}}
 level.ask_rain(15,79,15,80)
 for cz in [0,1]{for cx in [0,1]{_=level.cache.get(pack_chunk(cx,cz),READ_FULL,true,false)}}
 show(level.cache,5)
 // Cold multi-column ordinary dry-air clear tick still performs the
 // first and final fluid peeks, unlike the clear short tick.
 level.cache.clear()
 for cz in [0,1]{for cx in [0,1]{_=level.cache.get(pack_chunk(cx,cz),READ_FULL,true,false)}}
 for cz in [0,1]{for cx in [0,1]{_=level.cache.get(pack_chunk(cx,cz),READ_FULL,true,false)}}
 show(level.cache,6)
}
'''
(work/'src/probe.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
