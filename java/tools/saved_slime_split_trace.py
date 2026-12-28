"""Generate the scoped native split/constructor witness (plain NoAI, no loot).
Usage: python saved_slime_split_trace.py /path/to/native /path/to/calx /tmp/work
This is the split and constructor kernel, not a whole native server tick."""
import pathlib,sys,subprocess
src=pathlib.Path(sys.argv[1]).resolve()/'src'
work=pathlib.Path(sys.argv[3]).resolve()
(work/'src').mkdir(parents=True,exist_ok=True)
for module in ['math','java','random']:
    if not (work/'src'/module).is_dir(): (work/'src'/module).symlink_to(src/module,target_is_directory=True)
(work/'calx.toml').write_text('[package]\nname="slime_split_witness"\nversion="0.1.0"\n')
def native(file,part):
    text=(src/(file+'.calx')).read_text();begin=text.index(part);opening=text.index('{',begin);depth=1
    for i in range(opening+1,len(text)):
        ch=text[i]
        if ch=='{':depth+=1
        elif ch=='}':
            depth-=1
            if not depth:return text[begin:i+1]
    raise ValueError(part)
c='''module probe
import random.legacy.{LegacyRandom}
'''
c+=native('random/xoroshiro','pub fn mix_stafford13(')+'\n'+native('world/body','pub fn insecure_uuid(')+'\n'
c+='''
pub fn main(){
 for size in [1,2,3,4] {
  for base in [155i64,901i64,1098i64] {
    var r=LegacyRandom.new(mix_stafford13(base^1i64))
    _=insecure_uuid(mut r)
    _=r.next_float() // Living.made_drawing constructor yaw
    _=r.next_int_below(1000) // one living turn before hit
    let pitch=(r.next_float()-r.next_float())*0.2f32+1.0f32 // adult voice_pitch
    let before=r.raw_seed()
    let spacing=(0.52f32*f32.nearest(size))*1.0f32/2.0f32
    let count=if size<=1 { 0 } else { 2+r.next_int_below(3) }
    println("p {size} {base} {pitch.to_bits()} {before} {count}")
    for i in 0..count {
        let xd=(f32.nearest(i%2)-0.5f32)*spacing
        let zd=(f32.nearest(i/2)-0.5f32)*spacing
        let yaw=r.next_float()*360.0f32
        let id=i+2
        var child=LegacyRandom.new(mix_stafford13(base^i64(id)))
        let (hi,lo)=insecure_uuid(mut child)
        _=child.next_float()
        let x=8.5+f64(xd)
        let z=8.5+f64(zd)
        println("c {size} {base} {id} {hi} {lo} {x.to_bits()} {z.to_bits()} {yaw.to_bits()} {child.raw_seed()}")
    }
  }
 }
}
'''
# Verify that the pinned split source still contains these operations before giving
# the reduced native adapter authority over this exact kernel.
split=native('world/mob','fn split(mut self, heard:')
for term in ['2 + self.living.body.random.next_int_below(3)','self.width * self.scale() / 2.0f32','f32.nearest(i % 2) - 0.5f32','f32.nearest(i / 2) - 0.5f32','self.living.body.random.next_float() * 360.0f32','size: size / 2']:
    assert term in split,term
(work/'src/probe.calx').write_text(c)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
