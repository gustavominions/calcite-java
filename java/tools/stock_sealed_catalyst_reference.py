"""Source-derived sealed sculk cursor witness for stock Calx 0a957126."""
import argparse
import math
from pathlib import Path
import re
import struct

def arr(text,name):
    return [int(v) for v in re.findall(r"\d+",text.split("pub fn "+name+"()",1)[1].split("[",1)[1].split("]",1)[0])]
def packed(text,name):
    src=text.split("pub fn "+name+"()",1)[1].split("\n}",1)[0]
    vals=[int(v) for v in re.findall(r"\d+",src.split("let values:",1)[1].split("[",1)[1].split("]",1)[0])]
    lines=re.findall(r'"([^"]*)"',src.split("let lines:",1)[1].split("let alphabet",1)[0])
    alpha=re.search(r'let alphabet = "([^"]*)"',src).group(1)
    raw="".join(lines);i=0;out=[]
    while i<len(raw):
        n=alpha.index(raw[i]);i+=1
        if n==89:
            n+=alpha.index(raw[i]);i+=1
        out.append(vals[n])
    assert len(out)==37840,(name,len(out))
    return out

def solids(path):
    reg=(path/"src/registry/builtin.calx").read_text()
    blocks=re.findall(r'"([^"]*)"',next(l for l in reg.splitlines() if '5 => ["air"' in l))
    src=(path/"src/world/blocks.calx").read_text()
    first,default=arr(src,"first_states"),arr(src,"default_offsets")
    src=(path/"src/world/block_facts.calx").read_text()
    facts,fluid=packed(src,"state_facts"),packed(src,"state_fluids")
    flags=packed((path/"src/world/block_flags.calx").read_text(),"state_flags")
    for name in ("stone","sculk","obsidian","deepslate"):
        b=blocks.index(name);s=first[b]+default[b]
        assert facts[s]&2==0 and ((facts[s]>>7)&63)==63 and flags[s]&7==0 and fluid[s]==0,(name,s,facts[s],flags[s],fluid[s])
        print("solid",name,b,s,facts[s],flags[s],fluid[s])

def f32(x):
    return struct.unpack(">f",struct.pack(">f",x))[0]

ORIGIN=(1,6,1)
NEAR=(3,6,2)
FAR=(12,6,11)
DEFAULT=(7,6,6)
ISOLATED=(9,6,4)
SCULK={NEAR,(4,6,2),(3,6,3),FAR,(13,6,11),(12,6,12),(8,6,6)}
OFFSETS=[(x,y,z) for z in (-1,0,1) for y in (-1,0,1) for x in (-1,0,1) if 1<=abs(x)+abs(y)+abs(z)<=2]
def add(p,d):
    return tuple(x+y for x,y in zip(p,d))
def row(p,q,delay,decay,faces):
    return [*p,q,delay,decay,faces]

def witness():
    rows=[row(NEAR,1,0,1,63),row(FAR,500,0,1,1),row(NEAR,45,0,1,8),
          row(DEFAULT,40,0,1,3),row((5,6,10),99,0,0,2),row(ISOLATED,31,0,1,-1),
          row((4,6,2),25,3,1,6),row((3,6,3),25,3,1,6),
          row((1026,6,1),99,0,1,0),row((-2,6,4),0,0,1,0)]
    counter=0
    def draw(bound):
        nonlocal counter
        result=(counter*35)%bound;counter+=1
        print("draw",bound,result)
        return result
    for r in rows: print("input",*r)
    for turn in (1,2,3):
        print("turn",turn);done=[];representatives={};charges={};events=[]
        for r in rows:
            x,y,z,q,delay,decay,faces=r;p=(x,y,z)
            if max(abs(a-b) for a,b in zip(p,ORIGIN))>1024:continue
            if q>0:
                if delay>0:delay-=1
                else:
                    sculk=p in SCULK
                    if not sculk:
                        if decay==0:q=0
                    elif draw(10)==0:
                        d2=sum((a-b)**2 for a,b in zip(p,ORIGIN))
                        if draw(5)==0:
                            if d2<16:q-=1
                            else:
                                outer=f32(f32(math.sqrt(d2))-4)
                                factor=min(f32(f32(outer*outer)/400),1)
                                q-=max(1,int(f32(f32(q*factor)*.5)))
                    if q>0:
                        order=list(range(18))
                        for i in range(18,1,-1):
                            j=draw(i);order[i-1],order[j]=order[j],order[i-1]
                        destination=None
                        for i in order:
                            d=OFFSETS[i]
                            if sum(abs(a) for a in d)==1 and add(p,d) in SCULK:destination=add(p,d)
                        if destination is not None:p=destination;faces=0
                        elif sculk:faces=0
                        decay=1 if sculk else max(0,decay-1);delay=1
            if q<=0:events.append((*p,0));continue
            charges[p]=charges.get(p,0)+q
            next=row(p,q,delay,decay,faces)
            if p not in representatives:
                representatives[p]=len(done);done.append(next)
            else:
                k=representatives[p];old=done[k]
                if old[3]+q<=1000:
                    old[3]+=q;old[4]=min(old[4],delay)
                else:
                    if q<old[3]:representatives[p]=len(done)
                    done.append(next)
        # Original 32-slot Fastutil map, 24 max fill; this fixture cannot grow.
        assert len(charges)<=24
        keys=[None]*32
        for x,y,z in charges:
            h=((y+z*31)*31+x)*-1640531527&0xffffffff
            idx=(h^(h>>16))&31
            while keys[idx] is not None:idx=(idx+1)&31
            keys[idx]=(x,y,z)
        for p in reversed(keys):
            if p is None:continue
            faces=done[representatives[p]][6]
            if faces>=0:events.append((*p,(int(math.log1p(charges[p])/f32(2.3))+1)*64+faces))
        for r in done: print("row",*r)
        for e in events: print("event",*e)
        rows=done

if __name__=="__main__":
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument("calx_checkout",type=Path)
    args=ap.parse_args()
    solids(args.calx_checkout)
    witness()
