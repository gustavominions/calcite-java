#!/usr/bin/env python3
"""Extract stock tool rules from Calcite's item defaults."""
import argparse
import json
from pathlib import Path


def extract(source):
    body = source.read_text(encoding="utf-8").split("pub fn item_patches()", 1)[1].split("return [", 1)[1].split("\n    ]", 1)[0]
    rows = ["# calcite 26.4.1 tool defaults by item id"]
    for item, line in enumerate(line for line in body.splitlines() if line.strip()):
        patch = json.loads(json.loads(line.strip().removesuffix(",").replace(r"\{", "{").replace(r"\}", "}")))
        if "minecraft:tool" in patch:
            rows.append(f"{item}\t" + json.dumps(patch["minecraft:tool"], separators=(",", ":")))
    return "\n".join(rows) + "\n"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    args.output.write_text(extract(args.source), encoding="utf-8", newline="\n")
