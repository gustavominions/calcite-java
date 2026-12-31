#!/usr/bin/env python3
"""Materialize the pinned Calx weather/door-shape branch in a tiny local witness.

Supply the original source tree and output file. No Level/plugin/network
compiler dependency: the native weather algorithm and SHAPE_DOOR are copied
verbatim from source; the local holder adapter exposes only the accesses
used by this admitted branch.
"""
import sys, hashlib
from pathlib import Path
root, out = Path(sys.argv[1]), Path(sys.argv[2])
def pinned(path, digest):
    raw = (root / path).read_bytes()
    if hashlib.sha256(raw).hexdigest() != digest:
        raise ValueError("native source revision changed: " + path)
    return raw.decode()
ticks = pinned("src/world/random_ticks.calx",
               "7f7209b5f924acbba9e5b58c16b8c6f9c0ff9b2281fdfca1ca9c3c67513901ce")
shapes = pinned("src/worldgen/shapes.calx",
                "e08367f67d4dad924e072d30bb9cebc54717dd767e3d5af8b6b33f96bf92c2f5")
def extract(text, start, end):
    a = text.index(start)
    b = text.index(end, a + len(start))
    return text[a:b]
weather = extract(ticks, "fn weather<L:", "\n// The block named")
door = extract(shapes, "    if kind == SHAPE_DOOR {", "\n    return try more_shape")
dispatch = extract(ticks, "            // `WeatheringCopperDoorBlock.randomTick`", "\n        } else if kind == BERRY_BUSH")
template = Path(__file__).with_name("stock_copper_door_weather_fixture.calx.in").read_text()
assert template.count("/* WEATHER_SOURCE */") == template.count("/* DOOR_SHAPE_SOURCE */") == template.count("/* DOOR_TICK_SOURCE */") == 1
out.write_text(template.replace("/* WEATHER_SOURCE */", weather).replace("/* DOOR_SHAPE_SOURCE */", door).replace("/* DOOR_TICK_SOURCE */", dispatch))
