#!/usr/bin/env python3
"""Extract stock equipment slots and attribute modifiers from Calcite's item defaults."""
import argparse
import json
from pathlib import Path


def extract(defaults, item_registry):
    source = defaults.read_text(encoding="utf-8")
    body = source.split("pub fn item_patches()", 1)[1].split("return [", 1)[1].split("\n    ]", 1)[0]
    patches = []
    for line in body.splitlines():
        literal = line.strip().removesuffix(",")
        if not literal:
            continue
        patches.append(json.loads(json.loads(literal.replace(r"\{", "{").replace(r"\}", "}"))))
    names = {}
    for line in item_registry.read_text(encoding="utf-8").splitlines():
        fields = line.split("\t")
        if fields[0] == "I":
            names[int(fields[1])] = fields[2]
    if len(patches) != len(names) or set(names) != set(range(len(patches))):
        raise ValueError("item registry and defaults differ")
    rows = []
    for item, patch in enumerate(patches):
        equip = patch.get("minecraft:equippable", {})
        slot = equip.get("slot", "-") if isinstance(equip, dict) else "-"
        allowed = equip.get("allowed_entities", "-") if isinstance(equip, dict) else "-"
        if slot != "-":
            rows.append("\t".join(("E", str(item), slot, json.dumps(allowed, separators=(",", ":")))))
        modifiers = patch.get("minecraft:attribute_modifiers", [])
        if isinstance(modifiers, dict):
            modifiers = modifiers.get("modifiers", [])
        if not isinstance(modifiers, list):
            raise ValueError(f"invalid modifiers for {names[item]}")
        for modifier in modifiers:
            rows.append("\t".join(("A", str(item), modifier["slot"], modifier["type"],
                                   modifier["operation"], str(modifier["amount"]), modifier["id"])))
    return "# calcite 26.4.1 item defaults: equipment and attribute modifiers\n" + "\n".join(rows) + "\n"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("defaults", type=Path)
    parser.add_argument("items", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    args.output.write_text(extract(args.defaults, args.items), encoding="utf-8", newline="\n")
