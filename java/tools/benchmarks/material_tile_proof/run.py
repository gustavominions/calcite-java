"""Warmed sealed terrain comparison; use exact separate baseline and candidate classpaths."""
import argparse
import json
import os
from pathlib import Path
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))
import bench_oracle as b
from parity_inventory import read_sealed_cases
from reference_profiles import load_reference


def cpu(pid):
    fields = Path(f"/proc/{pid}/stat").read_text().rsplit(")", 1)[1].split()
    return (int(fields[11]) + int(fields[12])) / os.sysconf("SC_CLK_TCK")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", required=True, help="baseline Java classpath")
    ap.add_argument("--candidate", required=True, help="candidate Java classpath")
    ap.add_argument("--native-checkout", type=Path, required=True)
    ap.add_argument("--revision", default="3184491e")
    ap.add_argument("--surface-assets", required=True)
    ap.add_argument("--carver-assets", required=True)
    ap.add_argument("--java", default="java")
    ap.add_argument("--cpu", default="5")
    ap.add_argument("--warm", type=int, default=20)
    ap.add_argument("--sweeps", type=int, default=60)
    ap.add_argument("--output", type=Path, required=True)
    args = ap.parse_args()
    manifest, expected, _, _ = load_reference(args.native_checkout, args.revision)
    cases = read_sealed_cases(args.native_checkout, "terrain", manifest["fixture_files"])
    records = []
    for i, ident in enumerate(("amplified-origin", "overworld-origin"), 1):
        frame, _ = b.pack(cases[ident][1], "terrain", i)
        records.append((i, ident, frame, expected["terrain"]["hashes"][ident]))
    results, reference_blobs = [], {}
    for name in ("base", "candidate", "candidate", "base"):
        cp = args.base if name == "base" else args.candidate
        java = ["taskset", "-c", args.cpu, args.java, "-Xms512m", "-Xmx512m",
                "-XX:-UsePerfData", "-cp", cp, "calcite.oracle.Main",
                "--surface-assets", args.surface_assets, "--carver-assets", args.carver_assets]
        with b.adapter(java, args.native_checkout) as (proc, _, _):
            def sweep(check=True, record=False):
                for i, ident, frame, golden in records:
                    result, blobs = b.run_frame(proc, frame, i)
                    if check:
                        got = b.digest(result, blobs)
                        assert got == golden, (name, ident, got, golden)
                    if record:
                        assert reference_blobs.setdefault(ident, blobs) == blobs, (name, ident, "different blobs")
                        print(name, ident, b.digest(result, blobs), list(map(len, blobs)), flush=True)

            sweep(record=True)
            for _ in range(args.warm):
                sweep()
            begin = cpu(proc.pid)
            start = time.perf_counter()
            for _ in range(args.sweeps):
                sweep(False)
            wall = time.perf_counter() - start
            elapsed_cpu = cpu(proc.pid) - begin
            sweep()
            row = dict(variant=name, cpu_ms=elapsed_cpu * 1000 / args.sweeps,
                       wall_ms=wall * 1000 / args.sweeps)
            results.append(row)
            print(row, flush=True)
    args.output.write_text(json.dumps(results, indent=2))


if __name__ == "__main__":
    main()
