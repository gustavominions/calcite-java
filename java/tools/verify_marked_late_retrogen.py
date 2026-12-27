#!/usr/bin/env python3
"""Reproduce four independent native stock feature/carver blobs for CAL-3243."""
import argparse
import gzip
import hashlib
from pathlib import Path
import struct
import tempfile

from score_oracle import exchange
from verify_chunk_nbt_probe import adapter

NATIVE_SHA = "7a74ea653b08e45a6477dd72496fd91b462386f1a8f7d64af0d88313cc347cb2"
BUNDLE_SHA = "ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96"
FIXTURE_SHA = "1b976da168f1c11d2e461bee50adff091d962847559e2833b016d38310f0b710"
BORDER, CENTER = (0, 0), (1, -1)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def window(center):
    x, z = center
    return [(a, b) for b in range(z - 1, z + 2) for a in range(x - 1, x + 2)]


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--native-adapter", type=Path, required=True)
    p.add_argument("--bundle", type=Path, required=True)
    cli = p.parse_args()
    if digest(cli.native_adapter.read_bytes()) != NATIVE_SHA or digest(cli.bundle.read_bytes()) != BUNDLE_SHA:
        raise ValueError("not the recorded native executable and stock bundle")
    fixture = Path(__file__).resolve().parents[1] / "src/test/resources/calcite/world/native-marked-late-retrogen.bin.gz"
    expected = gzip.decompress(fixture.read_bytes())
    if digest(expected) != FIXTURE_SHA:
        raise ValueError("fixture receipt changed")
    first = window(BORDER)
    cases = [("features", "decorate", [BORDER]),
             ("features", "decorate", [BORDER, CENTER]),
             ("carvers", "carve", [pos for pos in first if pos != BORDER]),
             ("carvers", "carve", [pos for pos in window(CENTER) if pos not in first])]
    parts = []
    with tempfile.TemporaryDirectory(prefix="native-marked-late-") as directory:
        cwd = Path(directory)
        (cwd / "oracle/jars").mkdir(parents=True)
        (cwd / "oracle/jars/server-26.4.1.jar").symlink_to(cli.bundle.resolve())
        with adapter([str(cli.native_adapter.resolve())], cwd) as proc:
            for i, (probe, op, positions) in enumerate(cases):
                data = {"seed": "42", "settings": "minecraft:overworld", "level": [-64, 384],
                        "source": {"type": "minecraft:fixed", "biome": "minecraft:plains"},
                        "ops": [[op, *pos] for pos in positions]}
                if probe == "features":
                    data.update(shared=True, final=True)
                reply, blobs = exchange(proc, {"type": "run", "id": i, "probe": probe, "probe_version": 1,
                                               "input": data})
                if reply["status"] != "ok" or len(blobs) != 1:
                    raise ValueError("native case failed: " + str(reply))
                raw = blobs[0]
                parts.append(struct.pack(">I", len(raw)) + raw)
                print(probe, positions, len(raw), digest(raw))
    if b"".join(parts) != expected:
        raise ValueError("native bytes no longer equal the fixture")
    print("all four native blobs exact", FIXTURE_SHA)


if __name__ == "__main__":
    main()
