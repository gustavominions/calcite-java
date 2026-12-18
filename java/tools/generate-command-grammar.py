#!/usr/bin/env python3
"""Project the MIT Calcite command tree and builtin registry tables into a detached grammar.

No sealed cases, terminal commands, live permission providers, or Mojang game JAR are read.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess

REVISION = "2246d8100a78d9ab7784a3907e5d95fb0e051c80"


def frozen_text(root: Path, name: str) -> str:
    # Read the pinned Git object, not a dirty working-tree file.
    return subprocess.check_output(["git", "-C", str(root), "show", f"{REVISION}:{name}"], text=True)


def decode_list(literal: str):
    return json.loads(re.sub(r",\s*]$", "]", literal))


def table(source: str, name: str) -> list:
    start = re.search(r"^pub fn "+re.escape(name)+r"\(", source, re.M)
    if not start:
        raise ValueError("missing expected pinned table: "+name)
    match = re.search(r"\[[^\[\]]*\]", source[start.end():source.index("\n}", start.end())])
    if not match:
        raise ValueError("unable to find pinned list: "+name)
    values = decode_list(match.group())
    if not isinstance(values, list):
        raise ValueError("pinned table is not a list: "+name)
    return values


def builtin_entries(source: str, index: int) -> list[str]:
    match = re.search(r"^\s*"+str(index)+r"\s*=>\s*(\[[^\[\]]*\])",source,re.M)
    if not match:
        raise ValueError(f"missing builtin registry list {index}")
    return decode_list(match.group(1))


def write_ordinary_wire(path: Path, parents: list, facts: list, arg_types: list) -> None:
    eligible = set()
    lines = ["# MIT Calcite ordinary command wire metadata; pinned source: " + REVISION,
             "# node name parser suggestion (-1 = none)"]
    for i, (parent, fact) in enumerate(zip(parents, facts, strict=True)):
        if i != 0 and (parent not in eligible or (fact >> 3) & 7 > 1):
            continue
        eligible.add(i)
        if fact & 3 == 2:
            parser = fact >> 16
            suggestion = ((fact >> 6) & 7) - 1
            if suggestion not in (-1, 0):
                raise ValueError("unsupported ordinary wire suggestion")
            lines.append(f"{i}\t{arg_types[parser]}\t{parser}\t{suggestion}")
    assert len(eligible) == 26 and len(lines) == 12
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--upstream",required=True,type=Path)
    parser.add_argument("--output",required=True,type=Path)
    parser.add_argument("--ordinary-wire-output",type=Path)
    args = parser.parse_args()
    tree = frozen_text(args.upstream,"src/command/tree.calx")
    builtin = frozen_text(args.upstream,"src/registry/builtin.calx")
    parents, facts, names = (table(tree, name) for name in ("node_parents","node_facts","node_names"))
    properties = bytes(table(tree,"node_properties"))
    redirects = iter(table(tree,"node_redirects"))
    redirects = dict(zip(redirects,redirects,strict=True))
    registry_names = table(builtin,"builtin_names")
    arg_types = builtin_entries(builtin,registry_names.index("command_argument_type"))
    component_source = frozen_text(args.upstream,"src/registry/components.calx")
    runtime_only = re.search(r"(?ms)^fn transient_names\(.*?^}", component_source)
    if not runtime_only:
        raise ValueError("missing pinned transient component declaration")
    transient = set(re.findall(r'String\("([^"]+)"\)',runtime_only.group()))
    assert len(transient)==3
    projected = {}
    for name in ("entity_type","item","data_component_type","attribute","mob_effect","point_of_interest_type",
                 "particle_type","environment_attribute","custom_stat","data_component_predicate_type","potion","villager_type",
                 "worldgen/feature_type","worldgen/block_state_provider_type","sound_event","block","block_entity_type","consume_effect_type"):
        projected[name] = [entry for entry in builtin_entries(builtin,registry_names.index(name))
                           if name!="data_component_type" or entry not in transient]
    projected["any_data_component_type"] = builtin_entries(builtin,registry_names.index("data_component_type"))
    assert len(parents)==len(facts)==len(names)==2471
    lines = [
        "# MIT Calcite grammar projection, not a fixture or response table.",
        "# Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.",
        "# source_commit="+REVISION,
        "# command/tree.calx sha256="+hashlib.sha256(tree.encode()).hexdigest(),
        "# registry/builtin.calx sha256="+hashlib.sha256(builtin.encode()).hexdigest(),
        "# registry/components.calx sha256="+hashlib.sha256(component_source.encode()).hexdigest(),
        "# node id parent flags redirect name parser property_bytes end",
    ]
    pos = 0
    for i,(parent,fact,name) in enumerate(zip(parents,facts,names,strict=True)):
        nbytes = (fact>>9)&127
        assert pos+nbytes<=len(properties) and "\t" not in name and "\n" not in name
        parser_type = arg_types[fact>>16] if (fact&3)==2 else ""
        lines.append("\t".join(("node",str(i),str(parent),str(fact&63),str(redirects.get(i,-1)),name,
                                parser_type,properties[pos:pos+nbytes].hex(),"-")))
        pos += nbytes
    assert pos == len(properties)
    for registry, names in projected.items():
        for name in names:
            lines.append("entry\tminecraft:"+registry+"\tminecraft:"+name)
    args.output.write_text("\n".join(lines)+"\n",encoding="utf-8")
    if args.ordinary_wire_output is not None:
        write_ordinary_wire(args.ordinary_wire_output, parents, facts, arg_types)


if __name__ == "__main__":
    main()
