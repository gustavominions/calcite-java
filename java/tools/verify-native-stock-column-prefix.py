#!/usr/bin/env python3
"""Untimed source-matched native terrain columns, scalar and proved prefix."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys

sys.dont_write_bytecode = True
# Also allow running this file from a small compile-overlay workdir.
sys.path.insert(0, str(Path(__file__).resolve().parent))
from bench_oracle import adapter, digest, pack, run_frame

NATIVE_REV = "0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0"
NATIVE_SHA = "563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d"
SEEDS = (0, 1, -1, -(1 << 63), (1 << 63) - 1, -7365753926806909212, 0x8249efbc32142)
LEVELS = ((-64, 384), (-64, 192), (128, 192), (256, 64),
          (304, 16), (-64, 16), (32, 160), (80, 240))


def additional():
    mask = (1 << 64) - 1
    for seed in SEEDS:
        r = 123456781
        for level in LEVELS:
            ops = [["column", x, z] for x in range(-3, 1) for z in range(-3, 1)]
            ops.extend(("column", x, z) for x, z in (
                (29_999_984, -30_000_000), (-30_000_000, 29_999_984),
                (-1, 0), (0, -1), (-17, 15), (16, -16)))
            for _ in range(10):
                r = (r * 6364136223846793005 + 1) & mask
                x = (r >> 32) % 58_000_000 - 29_000_000
                r = (r * 6364136223846793005 + 1) & mask
                z = (r >> 32) % 58_000_000 - 29_000_000
                ops.append(("column", x, z))
            yield dict(id=f"extra-{seed}-{level[0]}-{level[1]}",
                       input=dict(seed=str(seed), settings="minecraft:overworld",
                                  level=level, ops=ops))


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--upstream", type=Path, required=True)
    p.add_argument("--native", type=Path, required=True)
    p.add_argument("--classes", required=True)
    p.add_argument("--surface-assets", type=Path, required=True)
    p.add_argument("--carver-assets", type=Path, required=True)
    p.add_argument("--output", type=Path, required=True)
    a = p.parse_args()
    upstream = a.upstream.resolve()
    assert subprocess.check_output(["git", "-C", str(upstream), "rev-parse", "HEAD"], text=True).strip() == NATIVE_REV
    assert hashlib.sha256(a.native.read_bytes()).hexdigest() == NATIVE_SHA
    source = json.loads((upstream / "cases/terrain/generated.json").read_text())["cases"]
    golden = json.loads((upstream / "expected/26.4.1/terrain.json").read_text())["hashes"]
    extra = list(additional())
    rows = []
    java = ["java", "-ea", "-Xmx512m"]
    tail = ["-cp", a.classes, "calcite.oracle.Main", "--surface-assets", str(a.surface_assets.resolve()),
            "--carver-assets", str(a.carver_assets.resolve())]
    # Both Java implementations, with the actual Calx executable, compare
    # all metadata and raw blobs; no comparison by hash alone.
    with adapter([str(a.native.resolve())], upstream) as (native, hn, _):
        with adapter(java + ["-Dcalcite.referenceStockColumnSkyPrefix=false"] + tail, upstream) as (base, ha, _):
            with adapter(java + ["-Dcalcite.referenceStockColumnSkyPrefix=true"] + tail, upstream) as (candidate, hb, _):
                assert hn["probes"]["terrain"] == ha["probes"]["terrain"] == hb["probes"]["terrain"] == 1
                for i, case in enumerate(source + extra, 1):
                    frame = pack(case, "terrain", i)[0]
                    expected = run_frame(native, frame, i)
                    if i <= len(source):
                        assert digest(*expected) == golden[case["id"]], ("native sealed differs", case["id"])
                    assert expected == run_frame(base, frame, i), ("scalar differs", case["id"])
                    assert expected == run_frame(candidate, frame, i), ("candidate differs", case["id"])
                    n = sum(map(len, expected[1]))
                    rows.append((case["id"], i <= len(source), len(case["input"]["ops"]), n, digest(*expected)))
    a.output.write_text("id\tsealed\tops\tblob_bytes\tdigest\n" +
                        "".join("\t".join(map(str, row)) + "\n" for row in rows))
    print(f"{len(source)} sealed frames and {len(extra)} fresh native column frames; "
          f"{sum(len(c['input']['ops']) for c in extra)} new columns; "
          f"{sum(row[3] for row in rows)} total blob bytes: scalar and prefix exact")


if __name__ == "__main__":
    main()
