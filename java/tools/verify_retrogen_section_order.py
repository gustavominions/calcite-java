#!/usr/bin/env python3
"""Reproduce the stock native section order witness without the Java candidate."""
import argparse
import hashlib
import json
from pathlib import Path
import struct
import tempfile

from score_oracle import exchange
from verify_chunk_nbt_probe import adapter


def compound_order(raw):
    """Read binary NBT in wire order; Python dictionaries retain insertion order."""
    at = 0

    def take(n):
        nonlocal at
        if n < 0 or at + n > len(raw):
            raise ValueError("truncated NBT")
        value = raw[at:at + n]
        at += n
        return value

    def number(fmt):
        return struct.unpack(fmt, take(struct.calcsize(fmt)))[0]

    def string():
        return take(number(">H")).decode()

    def val(tag):
        if tag == 10:
            out = {}
            while (kind := number("B")) != 0:
                key = string()
                if key in out:
                    raise ValueError("duplicate NBT field")
                out[key] = val(kind)
            return out
        if tag == 9:
            kind, n = number("B"), number(">i")
            return [val(kind) for _ in range(n)]
        if tag in (7, 11, 12):
            return take(number(">i") * {7: 1, 11: 4, 12: 8}[tag])
        if tag == 8:
            return string()
        return take({1: 1, 2: 2, 3: 4, 4: 8, 5: 4, 6: 8}[tag])

    if number("B") != 10 or string() != "":
        raise ValueError("expected named empty chunk root")
    document = val(10)
    if at != len(raw):
        raise ValueError("trailing NBT")
    return list(document["sections"][0])


def raw_written(blob):
    logs, = struct.unpack_from(">I", blob)
    at = 4
    for _ in range(logs):
        at += 5 + struct.unpack_from(">I", blob, at + 1)[0]
    if blob[at] != 1:
        raise ValueError("native chunk was not written")
    size, = struct.unpack_from(">I", blob, at + 1)
    start = at + 5
    if start + size > len(blob):
        raise ValueError("truncated native chunk")
    return blob[start:start + size]


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--native-adapter", type=Path, required=True)
    p.add_argument("--bundle", type=Path, required=True)
    cli = p.parse_args()
    receipt = json.loads((Path(__file__).resolve().parents[1] /
                          "docs/evidence/native-retrogen-section-order.json").read_text())
    if hashlib.sha256(cli.native_adapter.read_bytes()).hexdigest() != receipt["native_binary_sha256"]:
        raise ValueError("unrecognized native executable; create a separate receipt for another revision")
    if hashlib.sha256(cli.bundle.read_bytes()).hexdigest() != receipt["bundle_sha256"]:
        raise ValueError("unrecognized stock bundle")
    lights = "[B;" + ",".join(["1b"] * 2048) + "]"
    extras = {"BlockLight": "BlockLight:" + lights, "SkyLight": "SkyLight:" + lights,
              "noise_biomes": "noise_biomes:{palette:[plains]}"}
    with tempfile.TemporaryDirectory(prefix="native-retrogen-order-") as tmp:
        cwd = Path(tmp)
        (cwd / "oracle/jars").mkdir(parents=True)
        (cwd / "oracle/jars/server-26.4.1.jar").symlink_to(cli.bundle.resolve())
        with adapter([str(cli.native_adapter.resolve())], cwd) as proc:
            for i, case in enumerate(receipt["cases"]):
                extra = "".join("," + extras[key] for key in case["extra_fields"])
                snbt = ('{DataVersion:5141,xPos:0,yPos:-4,zPos:0,status:"minecraft:' +
                        case["status"] + '",isLightOn:1b,sections:[{Y:-4b,block_states:' +
                        '{palette:[{Name:"minecraft:stone"}]},biomes:{palette:["minecraft:plains"]}' +
                        extra + '}]}')
                reply, blobs = exchange(proc, {"type": "run", "id": i, "probe": "chunk_nbt",
                                               "probe_version": 1,
                                               "input": {"min_y": -64, "sections": 24, "snbt": snbt}})
                if reply["status"] != "ok" or len(blobs) != 1:
                    raise ValueError("native probe failed: " + str(reply))
                raw = raw_written(blobs[0])
                order = compound_order(raw)
                sha = hashlib.sha256(raw).hexdigest()
                if order != case["order"] or sha != case["sha256"] or len(raw) != case["bytes"]:
                    raise ValueError("native order/bytes changed: " + str((order, sha, len(raw))))
                print(case["status"], order, len(raw), sha)


if __name__ == "__main__":
    main()
