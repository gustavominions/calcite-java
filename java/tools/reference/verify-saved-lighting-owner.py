#!/usr/bin/env python3
"""Record the bounded Anvil owner fixture against pinned LightProbe (no game server)."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from score_oracle import exchange

UPSTREAM = "2246d8100a78d9ab7784a3907e5d95fb0e051c80"
CENTER = (-32, 0)
EDIT = (-497, -58, 7)
SAMPLES = [EDIT, (-497, -59, 7), (-496, -58, 7), (-498, -58, 7), (-497, -57, 7),
           (-490, -61, 7), (-504, -63, 7)]
STATES = [9099, 1, 0, 661, 0]


def case():
    columns = [(x, z) for x in range(-33, -30) for z in range(-1, 2)]
    ops = [["chunk", x, z] for x, z in columns]
    for x, z in columns:
        bx, bz = x * 16, z * 16
        ops.append(["fill", bx, -64, bz, bx, -64, bz, 661])
    for x, z in columns:
        ops.append(["sources", x, z])
    for x, z in columns:
        ops.extend([["retain", x, z, 1], *[["queue", 1, x, y, z, 1, 15] for y in range(-5, -2)]])
    ops.extend(["sections", x, z] for x, z in columns)
    ops.append(["run"])
    for x, z in columns:
        ops.extend([["enable", x, z, 1], ["retain", x, z, 0]])
    ops.append(["run"])

    def observe():
        for pos in SAMPLES:
            ops.append(["value", 0, *pos])
            ops.append(["value", 1, *pos])
        ops.extend(["light", *c] for c in columns)
    observe()
    for state in STATES:
        ops.extend([["set", *EDIT, state], ["run"]])
        observe()
    return {"min_y": -64, "sections": 1, "sky": 1, "ops": ops}


def compare(adapter, upstream, adapter_name):
    with subprocess.Popen(adapter, cwd=upstream, stdin=subprocess.PIPE, stdout=subprocess.PIPE) as proc:
        hello, blobs = exchange(proc, {"type": "hello", "protocol": 1})
        if (hello["adapter"] != adapter_name or hello["game_version"] != "26.4.1" or
                hello["probes"].get("light") != 1 or blobs):
            raise SystemExit("incorrect reference adapter identity")
        reply, blobs = exchange(proc, {"type": "run", "id": 1, "probe": "light",
                                      "case": "saved-lighting-owner-neighborhood", "input": case()})
        if reply.get("status") != "ok" or reply.get("output") != {} or len(blobs) != 1:
            raise SystemExit(f"unexpected reference reply: {reply!r}")
        bye, _ = exchange(proc, {"type": "bye"})
        if bye.get("type") != "bye" or proc.wait(timeout=10):
            raise SystemExit("incorrect reference shutdown")
        return blobs[0]


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--upstream", type=Path, required=True)
    p.add_argument("--native-adapter", type=Path)
    p.add_argument("--native-receipt", type=Path)
    p.add_argument("--vanilla-command", nargs="+", help="Optional pre-built pinned vanilla adapter invocation")
    p.add_argument("--write-reference", type=Path)
    p.add_argument("--write-input", type=Path)
    args = p.parse_args()
    if subprocess.check_output(["git", "-C", args.upstream, "rev-parse", "HEAD"], text=True).strip() != UPSTREAM:
        raise SystemExit("incorrect upstream SHA")
    if args.write_input:
        args.write_input.write_text(json.dumps(case(), indent=2) + "\n")
    native, vanilla = None, None
    if args.native_adapter:
        if args.native_receipt is None:
            raise SystemExit("supply the native receipt")
        receipt = json.loads(args.native_receipt.read_text())
        with args.native_adapter.open("rb") as binary:
            digest = hashlib.file_digest(binary, "sha256").hexdigest()
        if (receipt.get("source_commit") != UPSTREAM or receipt.get("binary_sha256") != digest
                or not receipt.get("release") or receipt.get("calx_commit") != "34c6db6258fa2dc92ddef2946e2702d3eb702c76"):
            raise SystemExit("incorrect pinned native build receipt")
        native = compare([str(args.native_adapter.resolve())], args.upstream, "calcite")
        print(f"Original Calcite: {len(native)} bytes, SHA-256 {hashlib.sha256(native).hexdigest()}")
    if args.vanilla_command:
        vanilla = compare(args.vanilla_command, args.upstream, "vanilla")
        print(f"Mojang vanilla: {len(vanilla)} bytes, SHA-256 {hashlib.sha256(vanilla).hexdigest()}")
    if native is not None and vanilla is not None and native != vanilla:
        raise SystemExit("native and vanilla differ; do not overwrite the baseline")
    if args.write_reference:
        data = native if native is not None else vanilla
        if data is None:
            raise SystemExit("a reference adapter is required")
        args.write_reference.write_bytes(data)


if __name__ == "__main__":
    main()
