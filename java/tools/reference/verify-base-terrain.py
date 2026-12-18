#!/usr/bin/env python3
"""Compare the four global-fluid base-terrain families with the pinned independent ground truths."""
import argparse
from collections import Counter
from contextlib import ExitStack, contextmanager
import hashlib
import json
import os
from pathlib import Path
import struct
import subprocess
import sys
import tempfile

sys.dont_write_bytecode = True
TOOLS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TOOLS))

from parity_inventory import MANIFEST, verify_native_receipt
from score_oracle import UPSTREAM_SHA, digest, exchange

SETTINGS = frozenset(("minecraft:nether", "minecraft:end", "minecraft:caves", "minecraft:floating_islands"))


@contextmanager
def reference(name, command, cwd):
    proc = subprocess.Popen([str(command.resolve())], cwd=cwd, stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    try:
        hello, blobs = exchange(proc, {"type": "hello", "protocol": 1})
        if (hello.get("adapter") != name or hello.get("game_version") != "26.4.1"
                or hello.get("probes", {}).get("terrain") != 1 or blobs):
            raise ValueError(f"invalid {name} greeting: {hello}")
        yield proc
        bye, blobs = exchange(proc, {"type": "bye"})
        if bye.get("type") != "bye" or blobs or proc.wait(timeout=15):
            raise ValueError(f"{name} did not exit cleanly")
    finally:
        if proc.poll() is None:
            proc.kill()
            proc.wait()
        proc.stdin.close()
        proc.stdout.close()


def compact_fixture(data, height):
    """Expand just the first chunk's independent RLE and append both generation heightmaps."""
    count, = struct.unpack_from(">I", data)
    d = hashlib.sha256()
    cells = 0
    for at in range(4, 4 + 8*count, 8):
        run, = struct.unpack_from(">I", data, at + 4)
        cells += run
        if cells > 256*height:
            raise ValueError("invalid terrain run length")
        d.update(data[at:at+4]*run)
    if cells != 256*height:
        raise ValueError("incomplete terrain fixture")
    start = 4+8*count
    d.update(data[start:start+2*256*4])
    return d.hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--upstream", type=Path, required=True)
    parser.add_argument("--native", type=Path, required=True)
    parser.add_argument("--receipt", type=Path, required=True)
    parser.add_argument("--vanilla", type=Path, required=True)
    parser.add_argument("--classes", type=Path, required=True)
    parser.add_argument("--scratch", type=Path, required=True)
    parser.add_argument("--report", type=Path)
    a = parser.parse_args()
    if subprocess.check_output(["git", "-C", a.upstream, "rev-parse", "HEAD"], text=True).strip() != UPSTREAM_SHA:
        raise ValueError("upstream must be the pinned checkout")
    verify_native_receipt(a.receipt, a.native, json.loads(MANIFEST.read_text()))
    all_cases = json.loads((a.upstream / "cases/terrain/generated.json").read_text())["cases"]
    goldens = json.loads((a.upstream / "expected/26.4.1/terrain.json").read_text())["hashes"]
    cases = [c for c in all_cases if c["input"]["settings"] in SETTINGS]
    if len(cases) != 21 or len(all_cases) != 83 or len(goldens) != 83:
        raise ValueError("incorrect pinned terrain fixtures")
    java_bin = Path(os.environ["JAVA_HOME"]) / "bin" if "JAVA_HOME" in os.environ else Path()
    options = []
    first = {}
    totals = Counter()
    combined = hashlib.sha256()
    a.scratch.mkdir(parents=True, exist_ok=True)
    with ExitStack() as stack:
        work = Path(stack.enter_context(tempfile.TemporaryDirectory(dir=a.scratch)))
        native = stack.enter_context(reference("calcite", a.native, a.upstream))
        vanilla = stack.enter_context(reference("vanilla", a.vanilla, work))
        classes = str(a.classes.resolve())
        subprocess.run([str(java_bin / "javac"), "--release", "21", "-cp", classes, "-d", work,
                        TOOLS / "BaseTerrainSample.java"], check=True)
        for index, case in enumerate(cases, 1):
            key, args = case["id"], case["input"]
            request = {"type": "run", "id": index, "case": key, "probe": "terrain", "input": args}
            responses = [exchange(proc, request) for proc in (native, vanilla)]
            if any(h.get("status") != "ok" or h.get("output") != {} or len(b) != 1 for h, b in responses):
                raise ValueError(f"invalid {key} reference response")
            if digest({}, responses[1][1]) != goldens[key]:
                raise ValueError(f"published hash changed: {key}")
            input_file = work / "case.json"
            input_file.write_text(json.dumps(args))
            actual = subprocess.check_output([str(java_bin / "java"), "-cp", os.pathsep.join((str(work), classes)),
                                               "calcite.world.BaseTerrainSample", input_file])
            original, mojang = (b[0] for _, b in responses)
            if mojang != original or actual != original:
                raise ValueError(f"{key} differs: " + ", ".join(
                    f"{label}={hashlib.sha256(data).hexdigest()}"
                    for label, data in zip(("original", "vanilla", "java"), (original, mojang, actual))))
            combined.update(original)
            totals.update(o[0] for o in args["ops"])
            if key.endswith("-origin"):
                first[key] = {"seed": args["seed"], "level": args["level"], "chunk": args["ops"][0][1:],
                              "sha256": compact_fixture(original, args["level"][1])}
            options.append({"id": key, "sha256": goldens[key]})
    report = {"source_commit": UPSTREAM_SHA, "sha256": combined.hexdigest(),
              "operations": totals, "cases": options, "compact_fixtures": first}
    if a.report:
        a.report.write_text(json.dumps(report, indent=2) + "\n")
    print(f"{len(cases)}/83 sealed terrain cases replayed in the no-local-aquifer subset: "
          f"{totals['fill']} chunks, {totals['column']} columns; exact on both axes; "
          f"SHA-256 {report['sha256']}")


if __name__ == "__main__":
    main()
