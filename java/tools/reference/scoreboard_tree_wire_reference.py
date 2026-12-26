"""Pinned native scoreboard subtree with a synthetic command carrier root."""
import argparse
import re
from pathlib import Path

def values(text,name):
    return [int(x) for x in re.findall(r"-?\d+",text.split("pub fn "+name+"()",1)[1].split("= [",1)[1].split("]",1)[0])]
def v(n):
    out=bytearray()
    while n>=128:out.append((n&127)|128);n>>=7
    return bytes(out+bytes([n]))
def string(name):
    encoded=name.encode("utf-8");return v(len(encoded))+encoded
def wire(src):
    tree=(src/"src/command/tree.calx").read_text()
    parent=values(tree,"node_parents") # first negative root is immaterial here
    facts=values(tree,"node_facts")
    props=bytes(values(tree,"node_properties"))
    names=re.findall(r'"([^"]*)"',tree.split("pub fn node_names()",1)[1].split("return [",1)[1].split("\n    ]",1)[0])
    assert len(parent)==len(facts)==len(names)==2471
    ids=re.findall(r'"([^"]*)"',next(l for l in (src/"src/protocol/ids.calx").read_text().splitlines() if '"bundle_delimiter", "add_entity"' in l))
    p=v(ids.index("commands"))+v(71)+bytes((0,1,1))
    cursor=0
    for i,f in enumerate(facts):
        size=(f>>9)&127;data=props[cursor:cursor+size];cursor+=size
        if not 2068<=i<=2137:continue
        kind=f&3;level=(f>>3)&7;which=(f>>6)&7
        flags=f&7
        if level>0:flags|=32
        if which:flags|=16
        children=[j-2067 for j in range(2068,2138) if parent[j]==i]
        p+=bytes((flags,))+v(len(children))+b"".join(v(j) for j in children)+string(names[i])
        if kind==2:
            p+=v(f>>16)+data
            if which:
                assert which==1
                p+=v(which-1)
    assert cursor==len(props)
    return p+v(0)
if __name__=="__main__":
    ap=argparse.ArgumentParser(description=__doc__);ap.add_argument("source",type=Path)
    print(wire(ap.parse_args().source).hex())
