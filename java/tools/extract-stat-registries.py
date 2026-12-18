#!/usr/bin/env python3
"""Generate the statistics built-in registry IDs from the original Calcite table."""
import argparse
import json
from pathlib import Path
import re

TABLES = ("stat_type", "block", "item", "entity_type", "custom_stat")
COUNTS = (9, 1311, 1686, 163, 78)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pinned_calcite", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    text = (args.pinned_calcite / "src/registry/builtin.calx").read_text()
    names = json.loads(re.search(r"fn builtin_names.*?return (\[[^\n]+\])", text, re.S)[1])
    output = ["# Calcite 26.4.1 statistics registries; IDs are zero-based row positions per table."]
    for table, count in zip(TABLES, COUNTS):
        entries = json.loads(re.search(r"^\s*" + str(names.index(table)) + r" => (\[[^\n]+\]),$", text, re.M)[1])
        if len(entries) != count or len(set(entries)) != count:
            raise ValueError(f"Wrong registry length or duplicate: {table}")
        if any(not re.fullmatch(r"(?:[a-z0-9_.-]+:)?[a-z0-9/_.-]+", key) for key in entries):
            raise ValueError(f"Invalid entry in {table}")
        output.extend(["[" + table + "]", *entries])
    args.output.write_text("\n".join(output) + "\n", encoding="ascii")


if __name__ == "__main__":
    main()
