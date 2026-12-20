#!/usr/bin/env python3
"""Generate template mob attribute bases from the pinned living-type facts."""
import hashlib
import json
import re
import sys
from pathlib import Path

SOURCE_SHA = "bbcb6ad56e5291cc45cc99fd786047565ba4e66a43b7b4210adf95b9f5c85888"
TYPES = ("villager", "iron_golem", "shulker", "evoker", "vindicator", "allay", "elder_guardian", "drowned",
         "piglin", "hoglin", "piglin_brute", "cat", "cow", "horse", "pig", "sheep", "camel", "zombie_villager")


def array(source, name):
    return re.search(rf"const {name}: \[[^\]]+\] = \[(.*?)\]", source, re.S)[1].split(", ")


def main():
    raw = Path(sys.argv[1]).read_bytes().replace(b"\r\n", b"\n")
    if hashlib.sha256(raw).hexdigest() != SOURCE_SHA:
        raise ValueError("unexpected entity facts")
    source = raw.decode()
    names = re.findall(r'"([^"]+)"', source.split("pub fn attribute_names()", 1)[1].split("\n}", 1)[0])
    ids = {name: int(index) for index, name in re.findall(r"(\d+) =>[^\n]*// minecraft:([a-z_]+)", source)}
    living = list(map(int, array(source, "LIVING_TYPES")))
    starts = list(map(int, array(source, "LIVING_ATTRIBUTE_STARTS")))
    attributes = list(map(int, array(source, "LIVING_ATTRIBUTES")))
    bases = list(map(float, array(source, "LIVING_ATTRIBUTE_BASES")))
    lines = ["package calcite.world;", "", "/** Default attribute bases from pinned stock living-type facts. */",
             "final class StockStructureMobAttributes {", "    private StockStructureMobAttributes() {}",
             "    record Base(String id,double value) {}", "    static Base[] forType(String id) {", "        return switch(id) {"]
    for name in TYPES:
        index = living.index(ids[name])
        lines.append(f'            case "minecraft:{name}" -> new Base[]{{')
        for i in range(starts[index], starts[index + 1]):
            lines.append(f'                new Base("minecraft:{names[attributes[i]]}",{bases[i]!r}),')
        lines.append("            };")
    lines.extend(['            default -> throw new UnsupportedOperationException("structure mob attributes: "+id);',
                  "        };", "    }", "}", ""])
    Path(sys.argv[2]).write_text("\n".join(lines), encoding="utf-8")


if __name__ == "__main__":
    main()
