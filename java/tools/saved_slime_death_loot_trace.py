"""Native selected ordinary slime table/XP/constructor kernel, world seed 42.
Usage: python saved_slime_death_loot_trace.py /path/to/native /path/to/calx /tmp/work
The production test independently authenticates the complete stock table from the server bundle."""
import sys,pathlib,subprocess
src=pathlib.Path(sys.argv[1]).resolve()/'src';work=pathlib.Path(sys.argv[3]).resolve()
(work/'src').mkdir(parents=True,exist_ok=True)
for module in ['math','java','random','hash']:
    if not (work/'src'/module).is_dir():(work/'src'/module).symlink_to(src/module,target_is_directory=True)
(work/'calx.toml').write_text('[package]\nname="slime_death_loot_witness"\nversion="0.1.0"\n')
def native(file,part):
    text=(src/(file+'.calx')).read_text();start=text.index(part);opening=text.index('{',start);depth=1
    for i in range(opening+1,len(text)):
        ch=text[i]
        if ch=='{':depth+=1
        elif ch=='}':
            depth-=1
            if not depth:return text[start:i+1]
    raise ValueError(part)
c='''module probe
import random.legacy.{LegacyRandom}
import random.xoroshiro.{XoroshiroRandom,hash_of,unmixed,mix_stafford13}
'''
for file,part in [('world/random_sequences','pub fn sequence_of('),('world/body','pub fn insecure_uuid('),('world/experience_orb','pub fn orb_value('),('world/experience_orb','pub fn orb_values(')]:
    c+=native(file,part)+'\n'
c+='''
pub fn main(){
 var seq=sequence_of(42i64,some(String("minecraft:entities/slime")))
 let sizes=[1,1,1,2,3,4,1,2,3,4,1,1]
 for i in 0..sizes.len(){
    let size=sizes[i]
    let base=155i64+i64.wrap(i)*791i64
    var parent=LegacyRandom.new(mix_stafford13(base^1i64))
    _=insecure_uuid(mut parent);_=parent.next_float()
    let pitch=(parent.next_float()-parent.next_float())*0.2f32+1.0f32
    let before=parent.raw_seed()
    let count=if size==1 {seq.next_int_below(3)} else {0}
    let (lo,hi)=seq.seeds()
    let existing=i==2usize
    var level_seed=9871i64+i64.wrap(i)
    // One existing merge at size 1; one natural merge of the two award
    // denominations of size 2, with no other candidate.
    if existing or i==3usize {
        loop {
            var trial=LegacyRandom.new(level_seed)
            let a=trial.next_int_below(40)
            if (existing and a==2) or (not existing and trial.next_int_below(40)==2) {break}
            level_seed+=1
        }
    }
    var level=LegacyRandom.new(level_seed)
    let values=orb_values(size)
    var picks=List<i32>()
    for _ in values {picks.push(level.next_int_below(40))}
    println("d {i} {size} {base} {level_seed} {count} {lo} {hi} {level.raw_seed()} {pitch.to_bits()} {before} {existing}")
    var cursor=if existing {2} else {1}
    if count>0 {
        cursor+=1
        var r=LegacyRandom.new(mix_stafford13(base^i64(cursor)))
        let (a,b)=insecure_uuid(mut r)
        _=r.next_float()*3.1415927f32*2.0f32
        let yaw=r.next_float()*360.0f32
        let vx=r.next_double()*0.2-0.1
        let vz=r.next_double()*0.2-0.1
        println("i {i} {cursor} {a} {b} {yaw.to_bits()} {vx.to_bits()} {0.2.to_bits()} {vz.to_bits()} {r.raw_seed()}")
    }
    var orbs=List<(i32,i32)>()
    if existing {orbs.push((2,1))}
    for j in 0..values.len(){
        let value=values[j]
        let pick=picks[j]
        var matched=0
        for (id,v) in orbs {if v==value and (id-pick)%40==0 {matched=id;break}}
        if matched!=0 {println("m {i} {matched} {value} {pick}");continue}
        cursor+=1
        var r=LegacyRandom.new(mix_stafford13(base^i64(cursor)))
        let (a,b)=insecure_uuid(mut r)
        let yaw=r.next_float()*360.0f32
        let vx=(r.next_double()*0.2-0.1)*2.0
        let vy=r.next_double()*0.2*2.0
        let vz=(r.next_double()*0.2-0.1)*2.0
        orbs.push((cursor,value))
        println("o {i} {cursor} {value} {pick} {a} {b} {yaw.to_bits()} {vx.to_bits()} {vy.to_bits()} {vz.to_bits()} {r.raw_seed()}")
    }
    if size<=1 {continue}
    let spacing=(0.52f32*f32.nearest(size))/2.0f32
    let n=2+parent.next_int_below(3)
    for j in 0..n {
        let xd=(f32.nearest(j%2)-0.5f32)*spacing
        let zd=(f32.nearest(j/2)-0.5f32)*spacing
        let yaw=parent.next_float()*360.0f32
        cursor+=1
        var r=LegacyRandom.new(mix_stafford13(base^i64(cursor)))
        let (a,b)=insecure_uuid(mut r)
        _=r.next_float()
        let x=8.5+f64(xd);let z=8.5+f64(zd)
        println("c {i} {cursor} {a} {b} {yaw.to_bits()} {x.to_bits()} {z.to_bits()} {r.raw_seed()}")
    }
 }
}
'''
# Application is the selected exact table branch; authenticate its full
# shape in Java, and confirm native one-positive-entry and no-enchantment gates.
loot=(src/'world/loot.calx').read_text()
assert 'if kept.len() == 1 {' in loot
assert 'if lv > 0 {' in loot[loot.index('} else if kind == "minecraft:enchanted_count_increase"'):]
(work/'src/probe.calx').write_text(c)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
