#!/usr/bin/env python3
"""Compare the built-in Java terrain fields with both independent 26.4.1 density adapters."""
import argparse
from contextlib import ExitStack, contextmanager
import hashlib
import json
import os
from pathlib import Path
import platform
import struct
import subprocess
import sys
import tempfile

sys.dont_write_bytecode = True
TOOLS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TOOLS))
from parity_inventory import MANIFEST, verify_native_receipt
from score_oracle import UPSTREAM_SHA, exchange

SETTINGS = ("overworld", "amplified", "large_biomes", "nether", "end", "caves", "floating_islands")
SEEDS = (0, 177449248576, -7350377995803481763)
VOLUMES = (
    (4, 5, 5, -145, -12, -232, 1, 1, 1), (3, 4, 5, 9912, 59, -8542, 2, 3, 2),
    (3, 5, 3, -73, 0, -41, 4, 4, 8), (4, 4, 4, -32, 40, -24, 4, 8, 8),
    (9, 18, 9, -8, 30, -8, 1, 1, 1), (8, 16, 8, 64, 32, 64, 1, 1, 1),
    (1, 9, 1, -84, 61, 148, 1, 1, 1), (4, 1, 5, -7, 64, -15, 1, 1, 1),
    (4, 1, 5, -7, 63, -15, 1, 1, 1), (1, 1, 1, -53, -33, 137, 3, 5, 2),
    (1, 1, 1, 0, -8, 0, 3, 5, 2), (5, 5, 5, -8, -8, -16, 4, 2, 2),
    (5, 5, 5, -10, -55, -2, 2, 2, 2), (4, 3, 2, -100, 24, 978, 17, 7, 9),
    (5, 1, 6, -257, -63, 223, 17, 3, 15), (4, 4, 2, 29999936, -8, -29999936, 8, 8, 8),
)


def points():
    coords = [(-16, -63, 0), (-17, -9, -183), (0, 0, 0), (32, 64, 16),
              (1155, 71, -12004), (23, -59, -227), (4, 0, 4)]
    state = 0x11af
    for _ in range(250):
        p = []
        for low, width in ((-42000, 84001), (-65, 394), (-42000, 84001)):
            state = (state * 1664525 + 1013904223) & 0xffffffff
            p.append(low + state % width)
        coords.append(tuple(p))
    return coords


@contextmanager
def start(kind, binary, cwd):
    with tempfile.TemporaryFile() as stderr:
        proc = subprocess.Popen([str(binary.resolve())], cwd=cwd, stdin=subprocess.PIPE,
                                stdout=subprocess.PIPE, stderr=stderr)
        try:
            hello, blobs = exchange(proc, {"type": "hello", "protocol": 1})
            if (hello.get("adapter") != kind or hello.get("game_version") != "26.4.1"
                    or hello.get("probes", {}).get("density") != 1 or blobs):
                raise ValueError(f"incorrect {kind} adapter greeting: {hello}")
            yield proc
            bye, blobs = exchange(proc, {"type": "bye"})
            if bye.get("type") != "bye" or blobs or proc.wait(timeout=15):
                raise ValueError(f"{kind} adapter did not terminate cleanly")
        except Exception:
            stderr.seek(0, os.SEEK_END)
            stderr.seek(max(0, stderr.tell() - 4096))
            print(stderr.read().decode(errors="replace"), file=sys.stderr)
            raise
        finally:
            if proc.poll() is None:
                proc.kill()
                proc.wait()
            proc.stdin.close()
            proc.stdout.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--upstream", type=Path, required=True)
    parser.add_argument("--native", type=Path, required=True)
    parser.add_argument("--receipt", type=Path, required=True)
    parser.add_argument("--vanilla", type=Path, required=True)
    parser.add_argument("--classes", type=Path, required=True)
    parser.add_argument("--scratch", type=Path, required=True)
    parser.add_argument("--report", type=Path)
    options = parser.parse_args()
    if subprocess.check_output(["git", "-C", options.upstream, "rev-parse", "HEAD"],
                               text=True).strip() != UPSTREAM_SHA:
        raise ValueError("reference checkout is not the pinned source")
    verify_native_receipt(options.receipt, options.native, json.loads(MANIFEST.read_text()))
    jdk = Path(os.environ["JAVA_HOME"]) / "bin" if "JAVA_HOME" in os.environ else Path()
    javac, java = str(jdk / "javac"), str(jdk / "java")
    cases = []
    total_sha = hashlib.sha256()
    compact_sha = hashlib.sha256()
    reference_sha = {label: hashlib.sha256() for label in ("calcite", "vanilla", "java")}
    options.scratch.mkdir(parents=True, exist_ok=True)
    with ExitStack() as stack:
        work = Path(stack.enter_context(tempfile.TemporaryDirectory(dir=options.scratch)))
        native = stack.enter_context(start("calcite", options.native, options.upstream))
        vanilla = stack.enter_context(start("vanilla", options.vanilla, work))
        classes = options.classes.resolve()
        subprocess.run([javac, "--release", "21", "-cp", str(classes), "-d", work,
                        TOOLS / "TerrainDensitySample.java"], check=True)
        coords = points()
        raw_points = b"".join(struct.pack(">iii", *v) for v in coords * 2)
        volumes = sum(v[0]*v[1]*v[2] for v in VOLUMES)
        ops = [o for i in range(2) for o in ([{"fn": i, "points": len(coords)}]
               + [{"fn": i, "volume": v} for v in VOLUMES])]
        (work / "points.bin").write_bytes(raw_points)
        for setting in SETTINGS:
            for seed in SEEDS:
                params = {"seed": str(seed), "settings": f"minecraft:{setting}", "cached": True,
                          "functions": [{"router": "final_density"}, {"router": "chunk_surface_level"}],
                          "ops": ops}
                want_count = 2 * (len(coords) + volumes)
                (work / "input.json").write_text(json.dumps(params))
                request = {"type": "run", "id": len(cases) + 1, "probe": "density",
                           "case": "java-built-in-terrain", "input": params}
                raw = []
                for label, proc in (("calcite", native), ("vanilla", vanilla)):
                    reply, blobs = exchange(proc, request, [raw_points])
                    if reply.get("status") != "ok" or len(blobs) != 1 or len(blobs[0]) != want_count * 4:
                        raise ValueError(f"invalid {label} result in {setting}/{seed}: {reply}")
                    raw.append(blobs[0])
                observed = subprocess.check_output([java, "-cp", os.pathsep.join((str(work), str(classes))),
                    "calcite.world.TerrainDensitySample", work / "input.json", work / "points.bin"])
                samples = dict(zip(("calcite", "vanilla", "java"), (*raw, observed)))
                for label, data in samples.items():
                    reference_sha[label].update(data)
                if raw[0] != raw[1] or observed != raw[0]:
                    bits = {label: hashlib.sha256(data).hexdigest() for label, data in samples.items()}
                    raise ValueError(f"{setting}/{seed}: result hashes (native, Mojang, Java) {bits}")
                total_sha.update(raw[0])
                if seed == SEEDS[0]:
                    start_surface = 4 * (len(coords) + volumes)
                    compact_count = 4 * (7 + VOLUMES[0][0]*VOLUMES[0][1]*VOLUMES[0][2]
                                          + VOLUMES[1][0]*VOLUMES[1][1]*VOLUMES[1][2])
                    for offset in (0, start_surface):
                        compact_sha.update(raw[0][offset:offset + 4*7])
                        vstart = offset + 4*len(coords)
                        compact_sha.update(raw[0][vstart:vstart + compact_count - 4*7])
                cases.append({"settings": setting, "seed": seed, "floats": want_count,
                              "sha256": hashlib.sha256(raw[0]).hexdigest(),
                              "references": {label: hashlib.sha256(data).hexdigest()
                                             for label, data in samples.items()}})
    report = {"source_commit": UPSTREAM_SHA, "cases": cases,
              "platform": platform.platform(),
              "reference_sha256": {label: value.hexdigest() for label, value in reference_sha.items()},
              "native_receipt_sha256": hashlib.sha256(options.receipt.read_bytes()).hexdigest(),
              "point_samples_per_field": len(cases)*len(coords), "volume_samples_per_field": len(cases)*volumes,
              "sha256": total_sha.hexdigest(), "compact_sha256": compact_sha.hexdigest()}
    if options.report:
        options.report.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(f"{len(cases)} exact cases, {2*len(cases)*(len(coords)+volumes)} float-bit samples; "
          f"SHA-256 {report['sha256']}; compact fixture {report['compact_sha256']}")


if __name__ == "__main__":
    main()
