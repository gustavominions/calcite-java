#!/usr/bin/env python3
"""Actual native dry local shape branches and state-ID projections."""
import hashlib, io, json, re, sys, zipfile
from pathlib import Path
root, out, jar=Path(sys.argv[1]),Path(sys.argv[2]),Path(sys.argv[3])
def source(path,digest):
    raw=(root/path).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=digest:
        raise ValueError("native revision changed: "+path)
    return raw.decode()
shapes=source("src/worldgen/shapes.calx","e08367f67d4dad924e072d30bb9cebc54717dd767e3d5af8b6b33f96bf92c2f5")
source("src/worldgen/survive.calx","d366c4e170c19a6eb5e9828f3953df8a140bd339198a2487ccff2a91152f65f8")
source("src/worldgen/facts.calx","793c342a77d3de6efb7cac105940708d49793ba060add56a04b4cd08bdb356ec")
source("src/world/states.calx","393bf3a2f553a9bf915a4585405643587e026543f81a9d82383a95ea0fb43ab4")
with zipfile.ZipFile(jar) as outer:
    entry=next(n for n in outer.namelist() if n.startswith("META-INF/versions/") and n.endswith(".jar"))
    with zipfile.ZipFile(io.BytesIO(outer.read(entry))) as inner:
        tag=inner.read("data/minecraft/tags/block/snow.json")
assert hashlib.sha256(tag).hexdigest()=="24d5e3b9042595e734d911caf4d1d59f8d27c865743fd7562fa72d32f0b5acd0"
assert json.loads(tag)["values"]==["minecraft:snow","minecraft:snow_block","minecraft:powder_snow"]
names=["SHAPE_STAIR","SHAPE_FENCE","SHAPE_IRON_BARS","SHAPE_HUGE_MUSHROOM","SHAPE_SNOWY"]
pieces="\n".join(re.search(r"(?ms)^    if kind == "+n+r" \{.*?^    \}",shapes).group() for n in names)
helpers="\n".join(re.search(r"(?ms)^fn "+n+r"\b.*?^\}",shapes).group()
                  for n in ["axis_x","exception_for_connection","stairs_shape","takes_shape"])
template=Path(__file__).with_name("stock_dry_shape_projection_fixture.calx.in").read_text()
out.write_text(template.replace("/* SHAPES_SOURCE */",pieces).replace("/* HELPERS_SOURCE */",helpers))
