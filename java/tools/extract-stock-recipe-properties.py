#!/usr/bin/env python3
"""Export only the property-set inputs from the exact local 26.4.1 bundle."""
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
COOKING = {"smelting", "blasting", "smoking", "campfire_cooking"}
SMITHING = {"smithing_trim", "smithing_transform"}
ID = re.compile(r"minecraft:[a-z0-9_./-]+")
HOLDER = re.compile(r"#?minecraft:[a-z0-9_./-]+")


def ingredient(value):
    if isinstance(value, str) and HOLDER.fullmatch(value):
        return value
    if isinstance(value, list) and value and all(isinstance(v, str) and ID.fullmatch(v) for v in value):
        return ",".join(value)
    raise ValueError("unsupported stock ingredient")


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
            kind = recipe["type"].removeprefix("minecraft:")
            if kind in COOKING:
                values = [ingredient(recipe["ingredient"])]
            elif kind in SMITHING:
                values = [ingredient(recipe["base"])] + [
                    ingredient(recipe[key]) if key in recipe else "-" for key in ("template", "addition")
                ]
            elif kind == "brewing":
                values = [ingredient(recipe[key]["item"]) for key in ("input", "reagent")]
            else:
                continue
            label = "minecraft:" + path[len(ROOT):-5]
            if not ID.fullmatch(label) or (rows and label <= rows[-1][0]):
                raise ValueError(f"invalid or unordered recipe {label}")
            rows.append((label, kind, *values))
    if len(rows) != 438:
        raise ValueError("incorrect stock property recipe row count")
    return ("\n".join("\t".join(row) for row in rows) + "\n").encode("ascii")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bundle", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    args.output.write_bytes(export(args.bundle))


if __name__ == "__main__":
    main()
