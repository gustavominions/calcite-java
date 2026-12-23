#!/usr/bin/env python3
"""Build a bounded local facts projection from authenticated pinned inputs."""
import argparse
import base64
import gzip
import hashlib
import io
import json
import re
import struct
from pathlib import Path
from zipfile import ZipFile

COUNT = 37840
BUNDLE = "20079a472e74225dc17f924ae69eb7710b372f58"
FACT = "9fe92b9319be1c30b3ab9f1ac1570c4397e1d607a7aa2df4004f2e679671de43"
FLAG = "ee1ab31b0976b0de3787bfffa3b684f445fd5cd9518dd3f3ab3a69af8a8b009f"


def checked(path, digest):
    raw = path.read_bytes()
    if hashlib.sha256(raw).hexdigest() != digest:
        raise ValueError(f"unexpected file digest: {path.name}")
    return raw.decode()


def array(text, name):
    return [
        int(part) for part in re.findall(r"\d+", re.search(rf"let {name}: List<u32> = \[(.*?)\]", text, re.S)[1])]


def table(text, function):
    s = text.split(f"pub fn {function}()", 1)[1].split("\n}", 1)[0]
    values = array(s, "values")
    lines = re.search(r"let lines: List<String> = \[(.*?)\n\s*\]", s, re.S)[1]
    line_data = "".join([json.loads(token) for token in re.findall(r'"(?:[^"\\]|\\.)*"', lines)])
    alphabet = re.search(r'let alphabet = "([^"]+)"', s)[1]
    digits = {ch: i for i, ch in enumerate(alphabet)}
    result, i = [], 0
    while i < len(line_data):
        digit = digits[line_data[i]]
        i += 1
        if digit == 89:
            digit += digits[line_data[i]]
            i += 1
        result.append(values[digit])
    if len(result) != COUNT:
        raise ValueError("unexpected number of states")
    return result


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("pinned_source", type=Path)
    ap.add_argument("bundle", type=Path)
    ap.add_argument("output", type=Path)
    ap.add_argument("--plain-post-shapes", type=Path, help="write the stock shape mask that needs no work when dry")
    ap.add_argument("--post-support", type=Path, help="write the stock static support and attachment tables")
    args = ap.parse_args()
    with args.bundle.open("rb") as f:
        if hashlib.file_digest(f, "sha1").hexdigest() != BUNDLE:
            raise ValueError("unexpected official bundle")
    source = args.pinned_source / "src/world"
    fact = checked(source / "block_facts.calx", FACT)
    flag = checked(source / "block_flags.calx", FLAG)
    traits = table(fact, "state_facts")
    state_fluids = table(fact, "state_fluids")
    flags = table(flag, "state_flags")
    occlusion = table(fact, "state_occlusion")
    pairs = array(fact.split("pub fn poi_states()",1)[1].split("\n}",1)[0], "pairs")
    types = dict(zip(pairs[::2], pairs[1::2]))
    raw_names = fact.split("pub fn class_names()", 1)[1].split("\n}", 1)[0]
    names = [json.loads(q) for q in re.findall(r'"[^"]+"', raw_names)]
    tables = {}
    for field in ("survive_classes", "place_on_classes", "shape_classes"):
        source_table = fact.split(f"pub fn {field}()",1)[1].split("\n}",1)[0]
        tables[field] = [names[i] if i<len(names) else "" for i in array(source_table, "classes")]
    if args.plain_post_shapes:
        shapes = tables["shape_classes"]
        bits = bytearray((len(shapes) + 7) // 8)
        # Native SHAPE_NONE, SHAPE_WATERLOGGED_ONLY and SHAPE_MANGROVE_ROOTS.
        quiet = {
            "BlockBehaviour", "SlabBlock", "ChainBlock", "TrapDoorBlock", "BaseRailBlock", "EnderChestBlock",
            "BarrierBlock", "CandleBlock", "ConduitBlock", "CopperGolemStatueBlock", "DecoratedPotBlock",
            "DriedGhastBlock", "HeavyCoreBlock", "LightBlock", "LightningRodBlock", "SculkSensorBlock",
            "SculkShriekerBlock", "ShelfBlock", "SignBlock", "WaterloggedTransparentBlock", "MangroveRootsBlock",
        }
        for index, shape in enumerate(shapes):
            if shape in quiet:
                bits[index // 8] |= 1 << (index % 8)
        args.plain_post_shapes.write_bytes(bits)
    if args.post_support:
        support = bytes(((t >> 7) & 63) | (((t >> 14) & 1) << 6) for t in traits)
        attachments = bytes(((t >> 7) | (t >> 25)) & 63 for t in traits)
        args.post_support.write_bytes(base64.b64encode(gzip.compress(support + attachments, mtime=0)) + b"\n")
    tags = dict(tables)
    tags["flammable"] = array(fact.split("pub fn flammable_blocks()",1)[1].split("\n}",1)[0], "blocks")
    tags["precipitation"] = {}
    tags["biome_features"] = {}
    with ZipFile(args.bundle) as outer, ZipFile(io.BytesIO(outer.read("META-INF/versions/26.4.1/server-26.4.1.jar"))) as inner:
        for path in sorted(inner.namelist()):
            if not path.startswith("data/") or not path.endswith(".json"):
                continue
            prefix, key = path[5:-5].split("/", 1)
            if key.startswith("worldgen/biome/"):
                entry = json.loads(inner.read(path))
                name = prefix + ":" + key.removeprefix("worldgen/biome/")
                tags["precipitation"][name] = entry["has_precipitation"]
                tags["biome_features"][name] = entry["features"]
            for category in ("placed_feature", "block_state_provider", "feature"):
                directory = f"worldgen/{category}/"
                if key.startswith(directory):
                    tags.setdefault(category, {})[prefix + ":" + key.removeprefix(directory)] = json.loads(inner.read(path))
            for name in ("block", "fluid", "worldgen/biome", "worldgen/placed_feature"):
                root = f"tags/{name}/"
                if key.startswith(root):
                    tags.setdefault(name, {})[prefix + ":" + key.removeprefix(root)] = json.loads(inner.read(path))["values"]
    result = io.BytesIO()
    result.write(struct.pack(">II", 0x43464631, COUNT))
    # Static facts, fluid kind/amount, packed block entity marker/face occlusion and optional point-of-interest type.
    for i in range(COUNT):
        result.write(struct.pack(">IBBh", traits[i], state_fluids[i], int(bool(flags[i] & 256)) | (occlusion[i] << 1) | (flags[i] & 128), types.get(i, -1)))
    result.write(json.dumps(tags,separators=(",",":"),sort_keys=True,ensure_ascii=True).encode("ascii"))
    payload = result.getvalue()
    with args.output.open("wb") as f, gzip.GzipFile(filename="", mode="wb", fileobj=f, mtime=0) as out:
        out.write(payload)
    print("decoded",hashlib.sha256(payload).hexdigest(),len(payload))
    print("encoded",hashlib.sha256(args.output.read_bytes()).hexdigest())


if __name__ == "__main__":
    main()
