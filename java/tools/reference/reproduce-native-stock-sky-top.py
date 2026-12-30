#!/usr/bin/env python3
"""Verify or regenerate the native stock pre_sky_top fixture from native helper stdout."""
import argparse
import hashlib
import json
import struct
from pathlib import Path

SHAPES = {
    "overworld": (-64, 384), "amplified": (-64, 384), "large_biomes": (-64, 384),
    "nether": (0, 128), "end": (0, 128), "caves": (-64, 192), "floating_islands": (0, 256),
}


def read_rows(data):
    off = 0
    rows = []
    for setting, (shape_min, shape_height) in SHAPES.items():
        for seed in (42, -7365753926806909212):
            for cx, cz in ((0, 0), (-3, 5), (1874998, -1874999)):
                for level_min, height in ((-64, 384), (-32, 336)):
                    enabled, skip, native_top, size = struct.unpack_from("<iiii", data, off)
                    off += 16
                    body = data[off:off + size]
                    off += size
                    assert len(body) == size and enabled in (0, 1)
                    runs, = struct.unpack_from(">I", body, 0)
                    cells = sum(struct.unpack_from(">I", body, 8 + i * 8)[0] for i in range(runs))
                    assert cells == height * 256
                    rows.append(dict(
                        id=len(rows) + 1, setting=setting, seed=str(seed), cx=cx, cz=cz,
                        min=level_min, height=height,
                        low=max(level_min, shape_min), high=min(level_min + height, shape_min + shape_height),
                        enabled=enabled, skip=skip, native_top=native_top,
                        bytes=size, sha256=hashlib.sha256(body).hexdigest(),
                    ))
    assert off == len(data)
    return rows


def main():
    p = argparse.ArgumentParser()
    p.add_argument("native_stdout", type=Path)
    p.add_argument("--fixture", type=Path, default=Path(__file__).parents[2] /
                   "src/test/resources/native-stock-sky-top/cases.json")
    p.add_argument("--write", action="store_true", help="replace fixture explicitly")
    opts = p.parse_args()
    rows = read_rows(opts.native_stdout.read_bytes())
    if opts.write:
        opts.fixture.write_text("[\n" + ",\n".join(json.dumps(x, separators=(",", ":")) for x in rows) + "\n]\n")
    else:
        assert rows == json.loads(opts.fixture.read_text())
    print(f"{len(rows)} native full terrain rows, {sum(r['bytes'] for r in rows)} bytes, "
          f"{sum(r['native_top'] < r['high'] for r in rows)} native sky suffixes")


if __name__ == "__main__":
    main()
