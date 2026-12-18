#!/usr/bin/env python3
"""Export locally the pinned carver parameters and biome selections; never ships the result."""
import argparse
import gzip
import hashlib
import io
import json
from pathlib import Path
from zipfile import ZipFile

BUNDLE_SHA1 = "20079a472e74225dc17f924ae69eb7710b372f58"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bundle", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    with args.bundle.open("rb") as f:
        if hashlib.file_digest(f, "sha1").hexdigest() != BUNDLE_SHA1:
            raise ValueError("incorrect 26.4.1 bundle")
    with ZipFile(args.bundle) as outer, ZipFile(io.BytesIO(outer.read("META-INF/versions/26.4.1/server-26.4.1.jar"))) as inner:
        root="data/minecraft/"
        configs, biomes, tags = {}, {}, {}
        for path in sorted(inner.namelist()):
            if not path.startswith(root) or not path.endswith(".json"):
                continue
            name=path[len(root):-5]
            if name.startswith("worldgen/carver/"):
                configs["minecraft:"+name[len("worldgen/carver/"):]]=json.loads(inner.read(path))
            elif name.startswith("worldgen/biome/"):
                biomes["minecraft:"+name[len("worldgen/biome/"):]]=json.loads(inner.read(path)).get("carvers",[])
            elif name.startswith("tags/worldgen/carver/"):
                tags["minecraft:"+name[len("tags/worldgen/carver/"):]]=json.loads(inner.read(path))["values"]
        cursor=json.loads(inner.read(root+"tags/block/uncarvable.json"))
        asset=json.dumps([configs,biomes,tags,cursor["values"]],separators=(",",":"),ensure_ascii=True)
        with args.output.open("wb") as f, gzip.GzipFile(filename="",mode="wb",fileobj=f,mtime=0) as z:
            z.write(asset.encode("ascii"))


if __name__=="__main__":
    main()
