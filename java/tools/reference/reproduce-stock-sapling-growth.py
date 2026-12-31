#!/usr/bin/env python3
"""Run the checked native random-tick branches and advanceTree body on an isolated stage fixture.

Usage: reproduce-stock-sapling-growth.py <source checkout> <pinned Calx compiler>
The fixture does not pretend to execute a placed tree feature.
"""
import hashlib, pathlib, re, shutil, subprocess, sys, tempfile

repo=pathlib.Path(sys.argv[1]).resolve()
compiler=pathlib.Path(sys.argv[2]).resolve()
def pinned(name,digest):
    raw=(repo/name).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=digest:
        raise ValueError("reference source changed: "+name)
    return raw.decode()
rt=pinned('src/world/random_ticks.calx','7f7209b5f924acbba9e5b58c16b8c6f9c0ff9b2281fdfca1ca9c3c67513901ce')
trees=pinned('src/world/trees.calx','12e2482c455545ad97a245cb0648c12b00222bfd2754b9d6f24ed0e9c20fb7f4')

def body(text,start,end):
    return text.split(start,1)[1].split(end,1)[0]

def function(text,name):
    return re.search(r'(?m)^((?:pub )?fn '+name+r'\b[^\n]*\{\n.*?^\})',text,re.S|re.M).group(1)

# The fixture's coordinates contain isolated saplings. Native grow_tree's
# no-mega branch is compiled too, never pretending to place a feature.
native_advance=function(trees,'advance_tree').replace('<L: BlockAccess + BlockLevel + RandomSource + LevelWriter>','').replace('level: mut L','level: mut Level').replace(' ! Thrown',' ! String')
native_grow=function(trees,'grow_tree').replace('<L: BlockAccess + BlockLevel + RandomSource>','').replace('level: mut L','level: mut Level').replace(' ! Thrown',' ! String').replace('level: mut Level','level: mut Level')
native_pair=function(trees,'two_by_two').replace('<L: BlockAccess>','').replace('level: L','level: Level').replace(' ! Thrown',' ! String')
native_flower=function(trees,'has_flowers').replace('<L: BlockAccess>','').replace('level: L','level: Level').replace(' ! Thrown',' ! String')
native_remove=function(trees,'remove_sapling').replace('<L: BlockAccess + BlockLevel>','').replace('level: mut L','level: mut Level').replace(' ! Thrown',' ! String')
grower='struct Grower {'+body(trees,'struct Grower {','/// `TreeGrower.growTree`')
grower=grower.replace('fn pick<R: RandomSource>(random: mut R,','fn pick(random: mut Level,')
# Exact SAPLING branch, and PROPAGULE branch (including hanging age control).
sapling=body(rt,'        } else if kind == SAPLING {\n','        } else if kind == COPPER_CHEST {')
propagule=body(rt,'        } else if kind == PROPAGULE {\n','        } else if kind == PITCHER {')

prefix=r'''module stock_sapling_growth_fixture
import random.legacy.{LegacyRandom}
pub struct Blocks{}
pub struct Codec{blocks:Blocks=Blocks{}}
pub struct Ids{water:u32=90u32,air:u32=0u32}
pub struct Facts{codec:Codec=Codec{},ids:Ids=Ids{}}
const UPDATE_LIMIT:i32=512
impl Blocks{
    pub fn name(self,s:u32)->String{
        _=self
        return String(["minecraft:air","minecraft:oak_sapling","minecraft:spruce_sapling","minecraft:birch_sapling","minecraft:jungle_sapling","minecraft:acacia_sapling","minecraft:cherry_sapling","minecraft:dark_oak_sapling","minecraft:pale_oak_sapling","minecraft:poplar_sapling","minecraft:mangrove_propagule"][usize(s)])
    }
}
impl Facts{
    pub fn block(self,s:u32)->u32{_=self;return s/10u32}
    pub fn get_bool(self,s:u32,n:str)->bool{_=self;assert(n=="hanging");return s>=105u32}
    pub fn get_int(self,s:u32,n:String)->i32?{_=self
        if n=="stage"{return some(i32.wrap(s%2u32))}
        assert(n=="age");return some(i32.wrap(s-105u32))
    }
    pub fn with_int(self,s:u32,n:String,v:i32)->u32 ! String{_=self
        if n=="stage"{assert(v==1);return s+1u32}
        assert(n=="age");return s+1u32
    }
    pub fn tag(self,n:String)->u32{_=self;assert(n=="minecraft:flowers");return 1u32}
    pub fn in_set(self,s:u32,set:u32)->bool{_=self;_=s;_=set;return false}
    pub fn is_water(self,s:u32)->bool{_=self;_=s;return false}
    pub fn default_state(self,s:u32)->u32{_=self;return s}
}
pub struct Level{now:u32,r:LegacyRandom,block:i32,sky:i32,darken:i32,writes:i32=0,flags:i32=0}
impl Level{
    pub fn next_int_below(mut self,b:i32)->i32{return self.r.next_int_below(b)}
    pub fn sky_darken(self)->i32{return self.darken}
    pub fn state(self,f:Facts,x:i32,y:i32,z:i32)->u32 ! String{_=f
        return if x==0 and y==0 and z==0{self.now}else{0u32}
    }
    pub fn has_feature(self,n:String)->bool{_=self;_=n;return true}
    pub fn grow_feature(self,n:String,x:i32,y:i32,z:i32)->bool ! String{_=self;_=n;_=x;_=y;_=z;panic("unexpected positive feature")}
    pub fn set_block(mut self,x:i32,y:i32,z:i32,s:u32,flags:i32)->bool{
        assert(x==0 and y==0 and z==0)
        self.now=s;self.writes+=1;self.flags=flags;return true
    }
    pub fn set_block_limited(mut self,x:i32,y:i32,z:i32,s:u32,flags:i32,limit:i32)->bool{_=limit;return self.set_block(x,y,z,s,flags)}
}
fn raw_brightness_at_least(level:Level,x:i32,y:i32,z:i32,darken:i32,min:i32)->bool{
    assert(x==0 and y==1 and z==0)
    return level.block>=min or level.sky-darken>=min
}
'''
program=prefix+grower+native_pair+"\n"+native_flower+"\n"+native_remove+"\n"+native_grow+"\n"+native_advance+"\n"
program+='fn tick(f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32) ! String{\n'
program+='    if f.block(state)==10u32{\n'+propagule+'    }else{\n'+sapling+'    }\n}\n'
program+=r'''
pub fn main(){
    for which in 1..11{
        for i in 0..4{
            if i==1 and which!=7 and which!=8{continue}
            if i>=2 and which!=10{continue}
            let state=u32.wrap(which*10+if i==2{5}else if i==3{8}else{i})
            for light in 0..4{
                let b=if light==3{9}else{0};let s=if light==1 or light==2{15}else{0}
                let d=if light==2{7}else{0}
                for seed in 0..32{
                    var l=Level{now:state,r:LegacyRandom.new(i64(seed)),block:b,sky:s,darken:d}
                    tick(Facts{},mut l,state,0,0,0)!
                    println("{which}\t{i}\t{light}\t{seed}\t{l.now}\t{l.writes}\t{l.flags}\t{l.r.raw_seed()}")
                }
            }
        }
    }
}
'''
with tempfile.TemporaryDirectory(prefix="native-saplings-") as work:
    path=pathlib.Path(work)
    shutil.copytree(repo/'src/random',path/'src/random')
    shutil.copytree(repo/'src/java',path/'src/java')
    src=path/'src/stock_sapling_growth_fixture.calx'
    src.write_text(program)
    subprocess.run([str(compiler),'build',str(src),'-o',str(path/'fixture')],cwd=path,check=True,stdout=sys.stderr)
    subprocess.run([str(path/'fixture')],check=True)
