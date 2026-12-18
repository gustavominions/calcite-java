#!/usr/bin/env python3
"""Read pinned structure and structure-set data into a local, non-distributed export."""
import argparse
import gzip
import hashlib
import io
import json
import struct
from pathlib import Path
from zipfile import ZipFile

BUNDLE_SHA1 = "20079a472e74225dc17f924ae69eb7710b372f58"


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("bundle", type=Path)
    p.add_argument("output", type=Path)
    a = p.parse_args()
    with a.bundle.open("rb") as f:
        if hashlib.file_digest(f, "sha1").hexdigest() != BUNDLE_SHA1:
            raise ValueError("incorrect 26.4.1 bundle")
    kinds = ("worldgen/structure_set/", "worldgen/structure/", "tags/worldgen/biome/")
    tables = [{}, {}, {}]
    templates = {}
    with ZipFile(a.bundle) as outer, ZipFile(io.BytesIO(outer.read("META-INF/versions/26.4.1/server-26.4.1.jar"))) as inner:
        for entry in sorted(inner.namelist()):
            if not entry.startswith("data/") or not entry.endswith((".json", ".nbt")):
                continue
            namespace, path = entry[5:].rsplit(".", 1)[0].split("/", 1)
            if entry.endswith(".nbt") and path.startswith("structure/"):
                # In the authenticated pack this first named list has exactly three int coordinates.
                prefix = b"\x0a\x00\x00\x09\x00\x04size\x03\x00\x00\x00\x03"
                with gzip.GzipFile(fileobj=io.BytesIO(inner.read(entry))) as template:
                    if template.read(len(prefix)) != prefix:
                        raise ValueError(f"unexpected template dimensions: {entry}")
                    size = struct.unpack(">iii", template.read(12))
                templates[f"{namespace}:{path.removeprefix('structure/')}"] = size
                continue
            if not entry.endswith(".json"):
                continue
            for directory, table in zip(kinds, tables):
                if path.startswith(directory):
                    table[f"{namespace}:{path[len(directory):]}"] = json.loads(inner.read(entry))
    content = json.dumps([*tables, templates], separators=(",", ":"), ensure_ascii=True).encode("ascii")
    with a.output.open("wb") as raw, gzip.GzipFile(filename="", mode="wb", fileobj=raw, mtime=0) as archive:
        archive.write(content)
    print("payload SHA-256", hashlib.sha256(content).hexdigest())
    print("archive SHA-256", hashlib.sha256(a.output.read_bytes()).hexdigest())


if __name__ == "__main__":
    main()
