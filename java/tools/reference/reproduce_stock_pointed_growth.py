#!/usr/bin/env python3
"""Extract pinned native pointed growth, transfer and vertical shape callbacks."""
import hashlib,re,sys
from pathlib import Path
root,out=Path(sys.argv[1]),Path(sys.argv[2])
def source(path,digest):
    raw=(root/path).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=digest: raise ValueError("native revision changed: "+path)
    return raw.decode()
sp=source("src/world/speleothem.calx","fd038d385f1ce08a700fa21bba5dc664a669efd662e71c6580ae14c3a6131ca4")
sh=source("src/worldgen/shapes.calx","e08367f67d4dad924e072d30bb9cebc54717dd767e3d5af8b6b33f96bf92c2f5")
def fn(text,name): return re.search(r"(?ms)^(?:pub )?fn "+name+r"\b.*?^\}",text).group()
functions="\n".join(fn(sp,n) for n in ("tip_toward","is_tip","free_hanging","unmerged_tip","speleothem_random",
    "start_of_stalactite","find_tip","fluid_above","receives","is_block","transfer_fluid","grow","tip_grows","grow_to","make","grow_below"))
shape="\n".join(fn(sh,n) for n in ("speleothem_updated","speleothem_toward"))
template=Path(__file__).with_name("stock_pointed_growth_fixture.calx.in").read_text()
out.write_text(template.replace("/* GROW_SOURCE */",functions).replace("/* THICKNESS_SOURCE */",shape))
