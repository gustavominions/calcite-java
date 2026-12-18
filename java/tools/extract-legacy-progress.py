#!/usr/bin/env python3
"""Extract only the pinned native tables used by pre-2700 player progress saves."""
import argparse
import json
from pathlib import Path
import re
import subprocess


PIN = "2246d8100a78d9ab7784a3907e5d95fb0e051c80"
SOURCE = "src/datafix/legacy_tables.calx"


def extract(source):
    def table(name):
        raw = re.search(r"pub fn " + name + r"\(\) -> [^{]+{\s*return (\[[\s\S]*?\])\s*}", source)
        if not raw:
            raise ValueError(f"missing pinned table: {name}")
        return json.loads(re.sub(r",\s*([\]\}])", r"\1", raw[1]))

    kinds = {"advancement", "biome", "block", "entity", "item", "stat"}
    for key, kind, before, after in zip(*(table("rename_" + name) for name in ("keys", "kinds", "from", "to")), strict=True):
        if key > 13430 and kind in kinds:
            for old, new in zip(before, after, strict=True):
                yield kind, key, old, new

    states = table("block_states")
    for name, index in zip(table("block_old_names"), table("block_old_ids"), strict=True):
        if 0 <= index < len(states) and states[index]:
            yield "legacy_block", 0, name, states[index].split("[", 1)[0]
    for name, new in zip(table("item_flattening_from"), table("item_flattening_to"), strict=True):
        if name.endswith(".0"):
            yield "legacy_item", 0, name[:-2], new
    for group, name in (("legacy_custom", "stats_custom"), ("legacy_entity", "stats_entities"),
                        ("legacy_item_group", "stats_item_groups"), ("legacy_entity_group", "stats_entity_groups")):
        for old, new in zip(table(name + "_from"), table(name + "_to"), strict=True):
            yield group, 0, old, new
    for name in table("stats_skip"):
        yield "legacy_skip", 0, name, "skip"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--upstream", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    source = subprocess.check_output(["git", "-C", str(args.upstream), "show", f"{PIN}:{SOURCE}"], encoding="utf-8")
    rows = ["# source: " + PIN + ":" + SOURCE]
    for row in extract(source):
        cells = tuple(map(str, row))
        if any("\t" in cell or "\n" in cell for cell in cells):
            raise ValueError(f"invalid delimiter in {cells}")
        rows.append("\t".join(cells))
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_bytes(("\n".join(rows) + "\n").encode("utf-8"))


if __name__ == "__main__":
    main()
