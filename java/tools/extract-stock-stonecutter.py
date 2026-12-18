#!/usr/bin/env python3
"""Export the ordinary stonecutter rows from a local, exact 26.4.1 server bundle."""
import argparse
import hashlib
import io
import json
import re
from pathlib import Path
from zipfile import ZipFile

BUNDLE_SHA256 = "ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96"
INNER = "META-INF/versions/26.4.1/server-26.4.1.jar"
ROOT = "data/minecraft/recipe/"
ID = re.compile(r"minecraft:[a-z0-9_./-]+")


def export(bundle):
    with bundle.open("rb") as source:
        if hashlib.file_digest(source, "sha256").hexdigest() != BUNDLE_SHA256:
            raise ValueError("incorrect pinned 26.4.1 bundle")
        source.seek(0)
        with ZipFile(source) as outer:
            inner = outer.read(INNER)

    rows = []
    with ZipFile(io.BytesIO(inner)) as jar:
        for path in sorted(jar.namelist()):
            if not path.startswith(ROOT) or not path.endswith(".json"):
                continue
            recipe = json.loads(jar.read(path))
            if recipe.get("type") != "minecraft:stonecutting":
                continue
            label = "minecraft:" + path[len(ROOT):-5]
            ingredient, result = recipe["ingredient"], recipe["result"]
            if not isinstance(result, dict) or set(result) - {"id", "count"}:
                raise ValueError(f"non-stock result for {label}")
            output, count = result["id"], result.get("count", 1)
            if any(not isinstance(v, str) or not ID.fullmatch(v) for v in (label, ingredient, output)):
                raise ValueError(f"non-stock ingredient or result for {label}")
            if type(count) is not int or not 1 <= count <= 99:
                raise ValueError(f"invalid result count for {label}")
            if rows and label <= rows[-1][0]:
                raise ValueError(f"duplicate or unordered recipe {label}")
            rows.append((label, ingredient, output, str(count)))
    if len(rows) != 382:
        raise ValueError("incorrect 26.4.1 stock stonecutter row count")
    return ("\n".join("\t".join(row) for row in rows) + "\n").encode("ascii")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bundle", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    args.output.write_bytes(export(args.bundle))


if __name__ == "__main__":
    main()
