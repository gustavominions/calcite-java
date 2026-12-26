"""Extract stock fence gate holder ordinals from pinned Calx toggle facts and registry."""
import argparse
from pathlib import Path
import re

def main():
    a=argparse.ArgumentParser(description=__doc__)
    a.add_argument("checkout",type=Path)
    args=a.parse_args()
    root=args.checkout/"src"
    registry=(root/"registry/builtin.calx").read_text()
    def entries(n):
        return re.findall(r'"([^"]*)"',re.search(r'^\s*'+str(n)+r' => \[(.*?)\],$',registry,re.M).group(1))
    sounds,blocks=entries(1),entries(5)
    facts=(root/"world/block_facts.calx").read_text()
    def data(n):
        return re.search(r'pub fn '+n+r'\(\).*?\[(.*?)\]',facts,re.S).group(1)
    kinds=list(map(int,re.findall(r'\d+',data('toggle_sound_blocks'))))
    on=re.findall(r'"([^"]*)"',data('toggle_sounds_on'))
    off=re.findall(r'"([^"]*)"',data('toggle_sounds_off'))
    assert len(kinds)==len(on)==len(off)
    rows=[(k,blocks[k],sounds.index(b),sounds.index(a)) for k,a,b in zip(kinds,on,off)
          if a.endswith('fence_gate.open')]
    assert len(rows)==13 and all(n.endswith('_fence_gate') for _,n,_,_ in rows)
    for row in rows: print(*row,sep='\t')

if __name__=='__main__':
    main()
