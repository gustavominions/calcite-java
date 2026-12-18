#!/usr/bin/env python3
"""Count kinds in the exact local 26.4.1 Calx book export and extract shaped entries."""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path

CENSUS_SHA256 = "c7d8eae60e69ff0664644d5bdfbaa271f1ce8839264ffbdfb1c46d6011f59bd0"
DISPLAY = ("shapeless", "shaped", "furnace", "stonecutter", "smithing")
SLOT = ("empty", "any_fuel", "with_any_potion", "only_with_component", "item", "item_stack",
        "tag", "dyed", "smithing_trim", "with_remainder", "composite")


class Wire:
    def __init__(self, body):
        self.body = body
        self.pos = 0

    def take(self, size):
        end = self.pos + size
        if self.pos > end or end > len(self.body):
            raise ValueError("truncated stock display")
        data = self.body[self.pos:end]
        self.pos = end
        return data

    def uint(self):
        value = 0
        for shift in range(0, 35, 7):
            b, = self.take(1)
            value |= (b & 127) << shift
            if b < 128:
                return value
        raise ValueError("bad stock VarInt")

    def holder_set(self):
        count = self.uint()
        if count:
            for _ in range(count - 1):
                self.uint()
        else:
            self.take(self.uint())

    def slot(self, counts, gaps):
        kind = self.uint()
        name = SLOT[kind]
        counts[name] += 1
        if kind in (2, 3, 7, 8, 9):
            gaps.add(name)
        if kind in (0, 1):
            return
        if kind == 4:
            self.uint()
        elif kind == 5:
            self.uint()  # item
            self.uint()  # count
            added, removed = self.uint(), self.uint()
            if added or removed:
                gaps.add("patched_item_stack")
            for _ in range(added):
                if self.uint() != 56:  # suspicious_stew_effects in the pinned builtin registry
                    raise ValueError("unexpected component in stock template")
                for _ in range(self.uint()):
                    self.uint()  # effect ID
                    self.uint()  # duration
            for _ in range(removed):
                self.uint()
        elif kind == 6:
            self.holder_set()
        else:
            children = self.uint() if kind == 10 else (1 if kind in (2, 3) else 2)
            for _ in range(children):
                self.slot(counts, gaps)
            if kind == 3:
                self.uint()  # component ID
            elif kind == 8 and not self.uint():  # the pinned stock trim patterns are holders
                raise ValueError("unexpected direct trim pattern")

    def display(self, counts, gaps):
        kind = self.uint()
        if kind == 1:
            self.uint()  # width
            self.uint()  # height
        inputs = self.uint() if kind in (0, 1) else (2, 1, 3)[kind - 2]
        for _ in range(inputs + 2):
            self.slot(counts, gaps)
        if kind == 2:
            self.uint()  # duration
            self.take(4)  # experience
        elif kind == 4:
            gaps.add("smithing_display")
        return DISPLAY[kind]


def audit(text):
    displays, slots, gaps, unsupported, groups = Counter(), Counter(), Counter(), Counter(), set()
    families = {}
    total = 0
    shaped = []
    for line in text.splitlines():
        key, family, packet = line.split("\t")
        wire = Wire(bytes.fromhex(packet))
        if wire.uint() != 0x4c:
            raise ValueError("expected recipe_book_add")
        count = wire.uint()
        row = families.setdefault(family, Counter(recipes=0, displays=0, typed=0))
        row.update(recipes=1, displays=count)
        for _ in range(count):
            if wire.uint() != total:
                raise ValueError("stock display sequence changed")
            missing = set()
            kind = wire.display(slots, missing)
            displays[kind] += 1
            group = wire.uint()
            if group:
                groups.add(group - 1)
            wire.uint()  # category
            if wire.uint():
                for _ in range(wire.uint()):
                    wire.holder_set()
            if wire.uint() not in (0, 1):  # notification only
                raise ValueError("unexpected stock catalog flag")
            if missing:
                gaps.update(missing)
                unsupported[kind] += 1
            else:
                row["typed"] += 1
            if family == "minecraft:crafting_shaped":
                if count != 1 or kind != "shaped" or missing:
                    raise ValueError("non-ordinary entry in shaped family")
                shaped.append(f"{key}\t{packet}\n")
            total += 1
        if wire.uint() != 0 or wire.pos != len(wire.body):
            raise ValueError("unexpected stock catalog trailer")
    return dict(families=families, display_kinds=displays, slot_occurrences=slots, gaps=gaps,
                unsupported_by_display=unsupported, total_displays=total, represented_groups=len(groups)), "".join(shaped)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("native", type=Path, help="original --catalog export")
    cli.add_argument("--shaped", type=Path, help="write the authenticated shaped subset here")
    args = cli.parse_args()
    with args.native.open("rb") as file:
        data = file.read(512 * 1024 + 1)
    if hashlib.sha256(data).hexdigest() != CENSUS_SHA256:
        cli.error("stock book census SHA-256 mismatch")
    census, shaped = audit(data.decode("ascii"))
    if args.shaped:
        args.shaped.write_bytes(shaped.encode("ascii"))
    print(json.dumps(census, indent=2, sort_keys=True))


if __name__ == "__main__":
    main()
