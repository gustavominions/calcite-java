#!/usr/bin/env python3
"""Replay the complete strict 26.4.1 surface material oracle against Java, native Calcite and Mojang."""
import argparse
from collections import Counter
from contextlib import ExitStack, contextmanager
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys

sys.dont_write_bytecode = True
TOOLS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TOOLS))

from parity_inventory import MANIFEST, verify_native_receipt
from score_oracle import UPSTREAM_SHA, digest, exchange


@contextmanager
def reference(name, command, cwd):
    proc = subprocess.Popen(command, cwd=cwd, stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    try:
        hello, blobs = exchange(proc, {"type": "hello", "protocol": 1})
        if (hello.get("adapter") != name or hello.get("game_version") != "26.4.1"
                or hello.get("probes", {}).get("surface") != 1 or blobs):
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


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--upstream", type=Path, required=True)
    parser.add_argument("--native", type=Path, required=True)
    parser.add_argument("--receipt", type=Path, required=True)
    parser.add_argument("--vanilla", type=Path, required=True)
    parser.add_argument("--surface-assets", type=Path, required=True)
    parser.add_argument("--classes", type=Path, required=True)
    parser.add_argument("--scratch", type=Path, required=True)
    parser.add_argument("--report", type=Path)
    a = parser.parse_args()
    if subprocess.check_output(["git", "-C", a.upstream, "rev-parse", "HEAD"], text=True).strip() != UPSTREAM_SHA:
        raise ValueError("upstream must be the sealed checkout")
    verify_native_receipt(a.receipt, a.native, json.loads(MANIFEST.read_text()))
    cases = json.loads((a.upstream / "cases/surface/generated.json").read_text())["cases"]
    goldens = json.loads((a.upstream / "expected/26.4.1/surface.json").read_text())["hashes"]
    if len(cases) != 246 or len(goldens) != 246:
        raise ValueError("incorrect sealed surface fixtures")
    java_bin = Path(os.environ["JAVA_HOME"]) / "bin" if "JAVA_HOME" in os.environ else Path()
    rows = []
    outcomes = Counter()
    operations = Counter()
    total = hashlib.sha256()
    a.scratch.mkdir(parents=True, exist_ok=True)
    # Do not retain the heavyweight vanilla/native allocator for the entire suite.
    for first in range(0, len(cases), 5):
        with ExitStack() as stack:
            streams = (
                stack.enter_context(reference("calcite", [str(a.native.resolve())], a.upstream)),
                stack.enter_context(reference("vanilla", [str(a.vanilla.resolve())], a.scratch)),
                stack.enter_context(reference("calcite-java", [str(java_bin / "java"), "-Xmx768m", "-XX:-UsePerfData",
                    "-cp", str(a.classes.resolve()), "calcite.oracle.Main", "--surface-assets", str(a.surface_assets.resolve())], a.scratch)),
            )
            for index, case in enumerate(cases[first:first + 5], first + 1):
                key, args = case["id"], case["input"]
                request = {"type": "run", "id": index, "case": key, "probe": "surface", "input": args}
                result = [exchange(stream, request) for stream in streams]
                if any(h.get("status") != "ok" for h, _ in result):
                    raise ValueError(f"invalid {key} result")
                pairs = [(h.get("output"), blobs) for h, blobs in result]
                raw_digests = [digest(o, b) for o, b in pairs]
                if pairs[0] != pairs[1] or pairs[1] != pairs[2] or raw_digests[1] != goldens[key]:
                    raise ValueError(f"{key}: native/Mojang/Java/golden hashes {[*raw_digests, goldens[key]]}")
                shape = "invalid" if "invalid" in pairs[0][0] else "rejected" if "exception" in pairs[0][0] else "generated"
                outcomes[shape] += 1
                if shape == "generated":
                    operations.update(step[0] for step in args["ops"])
                total.update(bytes.fromhex(raw_digests[1]))
                rows.append({"id": key, "sha256": raw_digests[1], "outcome": shape})
                print(f"{key}: exact {shape}", flush=True)
    report = {"source_commit": UPSTREAM_SHA, "sha256": total.hexdigest(), "outcomes": outcomes,
              "operations": operations, "cases": rows}
    if a.report:
        a.report.write_text(json.dumps(report, indent=2) + "\n")
    print(f"{len(rows)}/246 sealed exact on all three adapters; {dict(outcomes)}, "
          f"{dict(operations)}, aggregate oracle SHA-256 {report['sha256']}")


if __name__ == "__main__":
    main()
