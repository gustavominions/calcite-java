#!/usr/bin/env python3
"""Generate an unchanged MapData.update caller using one actual native
palette/heightmap body repeated by a read-only local fixture. Unexpected
hooks trap. No server, holder or native plugin host is linked.

Usage: python3 build-stock-map-sample-fixture.py CALX-SOURCE output.calx
Then run the output using pinned calx run --stdin src/test/stock_map_sample.calx.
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
               "registry.builtin": {"builtin_entries"},
               "registry.registry": {"Registry"}, "resources.identifier": {"Identifier"},
               "world.chunk": {"BlockStates", "Chunk", "WORLD_SURFACE"},
               "worldgen.facts": {"Facts"}}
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
            body = {'min_y': 'return self.body.min_y()',
                    'is_loaded': 'return true',
                    'world_surface': 'return self.body.height(WORLD_SURFACE,x & 15,z & 15)',
                    'state': 'return self.body.block(x & 15,y,z & 15)'}.get(f, f'panic("unexpected hook: {f}")')
            args=re.findall(r'\b(\w+): ',sig.split('self',1)[1])
            ignore='; '.join('_ = '+arg for arg in args)
            functions.append(f"    {sig} {{ {ignore+'; ' if ignore else ''}{body} }}")
        methods.append('impl ' + name + ' for Trap {\n' + '\n'.join(functions) + '\n}\n')
    # Reuse the pinned fully tagged stock Facts factory from the ordinary
    # native fixture. No generic block hooks are involved in this caller.
    code = (Path(__file__).with_name("stock_map_sample_fixture.calx.in")).read_text()
    imports.setdefault("registry.registry",set()).add("Tag as RegistryTag")
    imports.setdefault("world.entity_facts",set()).update({"path_block_tag_blocks","path_block_tag_names","path_fluid_tag_fluids","path_fluid_tag_names"})
    a.output.write_text('module test.stock_map_sample\n' +
        '\n'.join('import '+m+'.{'+', '.join(sorted(symbols))+'}' for m,symbols in sorted(imports.items())) +
        '\nstruct Trap { body:Chunk }\n'+'\n'.join(methods)+'\n'+code)


if __name__ == '__main__':
    main()
