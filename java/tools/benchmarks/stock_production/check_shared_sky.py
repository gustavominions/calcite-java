#!/usr/bin/env python3
"""Check the generated synthetic skylight witnesses against the pinned local adapter."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parents[2]))
from bench_oracle import exchange, pack, run_frame

PIN = "faf2c24c2dcfba01d0c4c6195a942c7e0902e8f1"
CASES = {f"{seed}-{mode}" for seed in (0, 42, -8675309) for mode in ("center", "halo")}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ("fixtures", "upstream", "native", "receipt"):
        parser.add_argument("--"+key, required=True, type=Path)
    args = parser.parse_args()
    receipt = json.loads(args.receipt.read_text())
    with args.native.open("rb") as stream:
        binary_hash = hashlib.file_digest(stream, "sha256").hexdigest()
    pinned = subprocess.check_output(["git", "-C", str(args.upstream), "rev-parse", "HEAD"], text=True).strip()
    if (pinned != PIN or receipt["source_commit"] != PIN or receipt["target"] != "src/rig/adapter.calx"
            or receipt["release"] is not True or receipt["binary_sha256"] != binary_hash):
        raise ValueError("native probe provenance does not match the pinned release")
    inputs = [json.loads(f.read_text()) for f in sorted(args.fixtures.glob("*.json"))]
    if len(inputs) != len(CASES) or {case["id"] for case in inputs} != CASES:
        raise ValueError("the six expected synthetic fixtures are required")
    with TemporaryDirectory() as home, subprocess.Popen(
            ["timeout", "30", str(args.native.resolve())], cwd=args.upstream, stdin=subprocess.PIPE,
            stdout=subprocess.PIPE, env={"PATH": os.defpath, "HOME": home, "LANG": "C.UTF-8"}) as proc:
        intro, blobs = exchange(proc, {"type": "hello", "protocol": 1})
        if intro.get("game_version") != "26.4.1" or intro.get("probes", {}).get("light") != 1 or blobs:
            raise ValueError("expected the 26.4.1 light/v1 probe")
        for i, case in enumerate(inputs, 1):
            frame, _ = pack(case, "light", i)
            output, blobs = run_frame(proc, frame, i)
            if output != {} or len(blobs) != 1 or (
                    hashlib.sha256(blobs[0]).hexdigest() != case["expected_sha256"]):
                raise ValueError("wrong light transcript: "+case["id"])
            print("exact:", case["id"])
        bye, blobs = exchange(proc, {"type": "bye"})
        if bye.get("type") != "bye" or blobs or proc.wait(timeout=5) != 0:
            raise ValueError("adapter did not close normally")


if __name__ == "__main__":
    main()
