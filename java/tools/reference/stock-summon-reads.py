"""CAL-3165 plain stock farm summon held read receipts against native cache.
Usage: python stock-summon-reads.py UPSTREAM CALX WORK
"""
import hashlib
import pathlib
import subprocess
import sys
src=pathlib.Path(sys.argv[1]).resolve()/'src';work=pathlib.Path(sys.argv[3]).resolve()
pins={
 'server/network.calx':'760288f7043b0f44c521d3cf08c24c45e5c48dae6b01f69a6a5174d1ebbdac16',
 'server/level.calx':'f1cd54a25c2978bafdefbcb638e5954f946d61ed2b3141df5188174f5cf8be26',
 'world/chunk_reads.calx':'f48bdf86bd44a3a8ce156f6665c03c99effa11cdbb8dd0288163996a90ee6acb',
 'world/pos.calx':'743884b72e3d34e5d12e6b7bda8cf4afb6a0f425d94cba55fca79d1c90c8bc18',
 'test/cal_3165.calx':'c0023f52182b5ac3c37aae5cb9aba61d53f2517578830f3f2dc536b9876b590f',
}
for name,digest in pins.items():
 if hashlib.sha256((src/name).read_bytes()).hexdigest()!=digest:raise ValueError(name)
def native(name,part):
 s=(src/name).read_text();a=s.index(part);b=s.index('{',a);d=1
 for i in range(b+1,len(s)):
  if s[i]=='{':d+=1
  elif s[i]=='}':
   d-=1
   if not d:return s[a:i+1]
 raise ValueError(part)
# Native finalize source's exact serial order; the local difficulty value
# is not consumed by StockFarmSpawn's five plain adult species.
network=(src/'server/network.calx').read_text()
summon=network[network.index('fn summon_command('):]
assert 'let local = self.difficulty_at(d, bx, by, bz)\n            let biome = self.levels[d].biome(bx, by, bz)' in summon
assert '_ = self.levels[d].peek_chunk(ChunkPos { x: x >> 4, z: z >> 4 })' in native('server/network.calx','fn difficulty_at(')
assert 'summoned == [READ_BIOMES, READ_FULL]' in (src/'test/cal_3165.calx').read_text()
target=work/'src/world/chunk_reads.calx';target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes((src/'world/chunk_reads.calx').read_bytes())
level='server/level.calx'
code='''module fixture
import world.chunk_reads.{ChunkReads,READ_FULL,READ_BIOMES,HELD_NONE,HELD_CHUNK,NOT_HELD}
'''+native('world/pos.calx','pub struct ChunkPos')+'\n'+native('world/pos.calx','impl ChunkPos')+'''
pub struct Level{asked_chunks:ChunkReads,region:i32?=none,spawn_biome:(i32,i32,i32,i32)?=none,last_biome:i32=0}
impl Level{
 fn full(self,pos:ChunkPos)->bool{return self.region==none and pos.z==0 and pos.x>=-1 and pos.x<=1}
 fn read_cache_held(self,key:i64,status:i64)->i64{return self.asked_chunks.held(key,status)}
 fn read_cache_hit(self,key:i64,status:i64,load:bool)->bool{return self.asked_chunks.hit(key,status,load)}
 fn read_cache_miss(self,key:i64,status:i64,there:bool,load:bool){self.asked_chunks.miss(key,status,there,load)}
 fn biome_unasked(mut self,x:i32,y:i32,z:i32)->i32{
  if self.full(ChunkPos{x:x>>4,z:z>>4}) and y>=-64{self.last_biome=1;return self.last_biome}
  panic("not a held physical biome")
 }
'''+ '\n'.join(native(level,n) for n in ['pub fn peek_chunk(self,','fn ask_biomes(self,','fn biome(mut self,'])+'''
}
pub fn main(){
 var level=Level{asked_chunks:ChunkReads.new()}
 let columns=[0,1,0,-1,1,0]
 for i in 0..columns.len(){
  let x=columns[i]*16+4
  assert(level.peek_chunk(ChunkPos{x:x>>4,z:0}),"missing held column")
  assert(level.biome(x,-55,4)==1,"missing stock biome")
  var line=String("")
  for j in 0usize..4{
   if let (key,status)=level.asked_chunks.slot(j){line="{line}{key}:{status},"}
  }
  assert(level.asked_chunks.pending()==0,"native no-load read queued a ticket")
  println("{i}|{line}")
 }
}
'''
(work/'calx.toml').write_text('[package]\nname="stock_summon_reads"\nversion="0.1.0"\n')
(work/'src/fixture.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/fixture.calx'],cwd=work,check=True)
