"""Native stock state/property, packet and Items-only empty update wire witness."""
import argparse
import ast
import pathlib
import re
import struct
import subprocess

REVISION = "0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0"


def read(repo, path):
    return subprocess.check_output(["git", "-C", str(repo), "show", f"{REVISION}:{path}"], text=True)


def enum_list(data, prefix):
    return re.findall(r'"([^"]*)"', next(line for line in data.splitlines() if prefix in line))


def vector(data, name):
    return ast.literal_eval(re.search(r"pub fn " + name + r"\(\).*?\n\s*return (\[.*\])", data, re.DOTALL).group(1).split("\n")[0])


def varint(value):
    encoded = bytearray()
    while value >= 128:
        encoded.append((value & 127) | 128)
        value >>= 7
    encoded.append(value)
    return bytes(encoded)


def reference(repo):
    tables = read(repo, "src/world/blocks.calx")
    first = vector(tables, "first_states")
    names = vector(tables, "property_names")
    values = vector(tables, "property_values")
    starts = vector(tables, "property_starts")
    props = vector(tables, "block_properties")
    builtin = read(repo, "src/registry/builtin.calx")
    block_names = enum_list(builtin, '5 => [')
    types = enum_list(builtin, '11 => [')
    ids = enum_list(read(repo, "src/protocol/ids.calx"), '"bundle_delimiter", "add_entity"')
    # The source's actual Items-only projection for a campfire; do not
    # serialize the rest of the saved block entity.
    source = read(repo, "src/world/block_entity_updates.calx")
    assert 'if kind == "minecraft:campfire" {\n        out.insert(String("Items"), copy_at(saved, "Items") ?? Tag.List(List<Tag>()))' in source
    pos = struct.pack(">Q", (6 << 38) | (8 << 12) | 6)
    tag = b"\x0a\x09\x00\x05Items\x00\x00\x00\x00\x00\x00"
    ent = varint(ids.index("block_entity_data")) + pos + varint(types.index("campfire")) + tag
    desired = {"facing": "north", "lit": "true", "signal_fire": "false", "waterlogged": "false"}
    for family in ("campfire", "soul_campfire"):
        block_id = block_names.index(family)
        offset = 0
        indexes = props[starts[block_id]:starts[block_id + 1]]
        assert [names[index] for index in indexes] == list(desired)
        for index in indexes:
            offset = offset * len(values[index]) + values[index].index(desired[names[index]])
        state = first[block_id] + offset
        body = varint(ids.index("block_update")) + pos + varint(state)
        print(f"W|{state}|{body.hex()}|{ent.hex()}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("native_checkout", type=pathlib.Path)
    reference(parser.parse_args().native_checkout)
