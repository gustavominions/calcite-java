#!/usr/bin/env python3
"""Trace the actual pinned native prove decisions on verified local stock data.

Adds only an output statement to the native function in a disposable exact
source archive. The original native checkout and official bundle are unchanged.
"""
import argparse
import hashlib
from pathlib import Path
import os
import subprocess
import tempfile
import tarfile

SOURCE = "0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0"
TERRAIN_SHA = "1fbdaa2985886ef8d1c978b5844e3728e9056f0a7a0e6eb99d2b33959e00940b"
BUNDLE_SHA = "ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96"
TRACE_SHA = "81a16f4757a91ff5651ba06855035b278ef3f27ad2b430725556d077cfc8a1a5"
NORMAL_SHA = "7ff2899f14e291c2ec8a0ec569e845c1bdd09b8d527b47b8b48d51dc7a80fbb7"
NEEDLE = """            k += 1
        }
    }
    ctx.put_f64(b_low)
    ctx.put_f64(b_high)
}"""

def normalized(raw):
    fields = []
    for line in raw.decode("ascii").splitlines():
        parts = line.split("|")
        if parts[0] == "case":
            fields.append(line)
            continue
        if parts[0] != "proof":
            raise ValueError("unexpected native proof row")
        tile, layer, kind, level, fluid = map(int, parts[1:])
        if kind == 0:
            rows = [-1] * 8
        elif kind == 1:
            rows = [-2] * 8
        elif kind == 2:
            # Native selected Overworld sky branch: the pinned default
            # water state is 89 and air is 0. Its proof cuts are above lava.
            assert -64 + layer * 8 >= -54
            rows = [(1 << 30) | (89 if -64 + 8 * layer + y < 63 else 0) for y in range(8)]
        elif kind == 3:
            rows = [(1 << 30) | (fluid if -64 + 8 * layer + y < level else 0) for y in range(8)]
        else:
            raise ValueError("unknown native cell kind")
        fields.append("|".join(["proof", str(tile), str(layer), *map(str, rows)]))
    return ("\n".join(fields) + "\n").encode("ascii")

def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("pinned_source", type=Path)
    ap.add_argument("compiler", type=Path)
    ap.add_argument("bundle", type=Path)
    ap.add_argument("output", type=Path)
    a = ap.parse_args()
    compiler = a.compiler.resolve()
    version_text = subprocess.check_output([str(compiler), "--version"], text=True)
    if "ff3db0faa923" not in version_text:
        raise ValueError("expected pinned ff3db0fa Calx compiler")
    pinned = a.pinned_source.resolve()
    version = subprocess.check_output(["git", "-C", str(pinned), "rev-parse", "HEAD"], text=True).strip()
    if version != SOURCE:
        raise ValueError("incorrect pinned source")
    with a.bundle.open("rb") as f:
        if hashlib.file_digest(f, "sha256").hexdigest() != BUNDLE_SHA:
            raise ValueError("incorrect stock server bundle")
    with tempfile.TemporaryDirectory(prefix="native-early-tile-proof-") as tmp:
        root = Path(tmp)
        p = subprocess.Popen(["git", "-C", str(pinned), "archive", "HEAD", "src", "bench/properties", "calx.toml"], stdout=subprocess.PIPE)
        with tarfile.open(fileobj=p.stdout, mode="r|") as archive:
            archive.extractall(root, filter="data")
        if p.wait() != 0:
            raise RuntimeError("cannot archive native source")
        terrain = root / "src/worldgen/terrain.calx"
        binary = terrain.read_bytes()
        if hashlib.sha256(binary).hexdigest() != TERRAIN_SHA:
            raise ValueError("incorrect terrain source")
        source = binary.decode("utf-8")
        if source.count(NEEDLE) != 1:
            raise ValueError("unexpected prove function")
        terrain.write_text(source.replace(NEEDLE, '            println("proof|{t}|{j}|{cells.kinds[at]}|{cells.levels[at]}|{cells.fluids[at]}")\n' + NEEDLE))
        fixture = Path(__file__).with_name("native_early_tile_trace.calx")
        (root / "src/native_early_tile_trace.calx").write_bytes(fixture.read_bytes())
        jars = root / "oracle/jars"
        jars.mkdir(parents=True)
        (jars / "server-26.4.1.jar").symlink_to(a.bundle.resolve())
        env = dict(os.environ, CALX_NO_UPDATE_CHECK="1", CALX_CACHE=str(root / "cache"))
        subprocess.run([str(compiler), "build", "--release", "src/native_early_tile_trace.calx", "-o", str(root / "trace")],
                       cwd=root, env=env, check=True)
        raw = subprocess.check_output([str(root / "trace")], cwd=root)
    if hashlib.sha256(raw).hexdigest() != TRACE_SHA or hashlib.sha256(normalized(raw)).hexdigest() != NORMAL_SHA:
        raise ValueError("native proof trace differs")
    a.output.write_bytes(raw)
    print(len(raw), TRACE_SHA, NORMAL_SHA)

if __name__ == "__main__":
    main()
