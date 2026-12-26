#!/usr/bin/env python3
"""Generate an unchanged MapData.update caller with an always-unloaded trap Level.

Usage: python3 build-clipped-map-window-fixture.py CALX-SOURCE output.calx
Place output in an isolated copy of src/rig as port_clipped_map.calx, then
calx build src/rig/port_clipped_map.calx -o probe && ./probe
"""
from argparse import ArgumentParser
from pathlib import Path
import re


def main():
    p = ArgumentParser(description=__doc__)
    p.add_argument('source', type=Path)
    p.add_argument('output', type=Path)
    a = p.parse_args()
    src = a.source / "src"
    imports = {"world.maps": {"Carrier", "MapData", "Maps"},
               "registry.builtin": {"builtin_names", "builtin_entries"},
               "registry.registry": {"Registry"}, "resources.identifier": {"Identifier"},
               "world.chunk": {"BlockStates"}}
    methods = []
    for mod, name in [('worldgen.access', 'BlockAccess'), ('world.block_level', 'BlockLevel')]:
        text = (src / (mod.replace('.', '/') + '.calx')).read_text()
        iface = text.split('pub interface ' + name + ' {', 1)[1].split('\n}', 1)[0]
        sigs = [s.strip() for s in iface.splitlines() if s.startswith('    fn ') and '{' not in s]
        sigtc = ' '.join(sigs)
        def needed(symbol):
            return bool(re.search(r'\b' + symbol + r'\b', sigtc))
        for m, symbols in re.findall(r'^import ([\w.]+)\.\{([^}]+)\}', text, re.M):
            for sym in symbols.split(', '):
                if needed(sym):
                    imports.setdefault(m, set()).add(sym)
        local = {sym for sym in re.findall(r'^pub (?:struct|enum) (\w+)', text, re.M) if needed(sym)}
        imports.setdefault(mod, set()).update(local | {name})
        functions = ["    type NoticeLevel = Trap"] if name=="BlockLevel" else []
        for sig in sigs:
            sig=sig.replace("Self.NoticeLevel","Trap")
            f = re.match(r'fn (\w+)', sig).group(1)
            body = {'min_y': 'return -64', 'is_loaded': 'return false'}.get(f, f'panic("unexpected hook: {f}")')
            args=re.findall(r'\b(\w+): ',sig.split('self',1)[1])
            ignore='; '.join('_ = '+arg for arg in args)
            functions.append(f"    {sig} {{ {ignore+'; ' if ignore else ''}{body} }}")
        methods.append('impl ' + name + ' for Trap {\n' + '\n'.join(functions) + '\n}\n')
    # Use the stock facts factory from the matching native test. No server,
    # native plugin host or loaded world is built or needed by this witness.
    test = (src / 'test/cal_1445.calx').read_text()
    facts = test[test.index('fn full_id('):test.index('fn named(')]
    code = '''pub fn main(){
    let f=builtin_facts()
    var maps=Maps()
    let colors=maps.map_colors(f)
    let level=Trap{}
    for scale in 0..5 {
        let blocks=1<<scale
        let r=128/blocks
        let px=[-r,-r+1,127+r,126+r,64,64,64,64]
        let py=[64,64,64,64,-1-r,-r,129+r,128+r]
        for i in 0usize..8 {
            for ceil in [false,true] {
                var d=MapData.fresh(0.0,0.0,scale,true,true,String("minecraft:overworld"))
                d.center_x=175;d.center_z=-319
                let x=f64(175+(px[i]-64)*blocks-(if px[i]<64 {blocks-1}else{0}))+0.75
                let z=f64(-319+(py[i]-64)*blocks-(if py[i]<64 {blocks-1}else{0}))+0.25
                let me=Carrier{entity:1,serial:1,name:String("holder"),dimension:String("minecraft:overworld"),x:x,z:z,y_rot:15.0f32,hidden:false,maps:[(String("minecraft:filled_map"),1)]}
                let before=d.colors.copy()
                var needs_chunks=false
                for _ in 0..16 {
                    let missing=d.update(f,level,colors,me.copy(),ceil,false)!
                    if not missing.is_empty(){needs_chunks=true;break}
                }
                assert(d.colors==before,"unloaded or entirely clipped cannot change pixels")
                assert(needs_chunks==(not ceil and i%2usize==1usize),"unexpected read at scale={scale} i={i} ceil={ceil}")
                println("{scale} {i} {ceil} {needs_chunks}")
            }
        }
    }
}
'''
    a.output.write_text('module rig.port_clipped_map\n' +
        '\n'.join('import '+m+'.{'+', '.join(sorted(symbols))+'}' for m,symbols in sorted(imports.items())) +
        '\nstruct Trap {}\n'+'\n'.join(methods)+'\n'+facts+code)


if __name__ == '__main__':
    main()
