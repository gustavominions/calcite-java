#!/usr/bin/env python3
"""Re-use the real native A* scratch across the existing native farm scenes."""
import hashlib,sys
from pathlib import Path
root,out=Path(sys.argv[1]),Path(sys.argv[2])
def source(path,sha):
    raw=(root/path).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=sha:
        raise ValueError("native revision changed: "+path)
    return raw.decode()
source("src/world/paths.calx","dbae887eca4e161ca8758375adf2d9cb7cf94290178ca77e3202afa6c63b26e2")
source("src/world/path_finder.calx","576cfd8ee4fc15ee50147c0b57d3a89b4699682e5d0f5df46c51b9f60d988ea7")
source("src/world/navigation.calx","7dc0ecabc381ac0c6cb25e4f4930d71d10e14071c965558d6d35e0fb38c618c0")
fixture=source("java/tools/reference/stock_ground_animal_path_fixture.calx","f0aa25252e5e136fc150778933edd233ead46e1b33b7365a4e113f5e2ea00d1f")
# Keep the original fresh raw path-type cache per search, not cached
# geometry from another level. Only the native scratch changes owners.
start="    for s in 0..=11{for base in [0,-16]{for kind in 0..5{"
before="        var random=LegacyRandom.new(1785);var cache=PathTypeCache.new()"
end="        println(\"\")\n    }}}"
assert fixture.count(start)==fixture.count(before)==fixture.count(end)==1
fixture=fixture.replace(start,"    var scratch_owner=PathTypeCache.new()\n"+start)
fixture=fixture.replace(before,before+"\n        cache.put_scratch(scratch_owner.take_scratch())")
fixture=fixture.replace(end,"        scratch_owner.put_scratch(cache.take_scratch())\n"+end)
out.write_text(fixture)
