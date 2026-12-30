#!/usr/bin/env python3
"""Verify exact raw stock five-grid density outputs with the pinned native rig."""
import argparse
import hashlib
import json
from pathlib import Path
import shlex
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import bench_oracle as b


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--upstream", type=Path, required=True)
    parser.add_argument("--native", required=True)
    parser.add_argument("--fixtures", type=Path, default=Path(__file__).resolve().parents[2] /
                        "src/test/resources/native-stock-five-grid/cases.json")
    args = parser.parse_args()
    cases = json.loads(args.fixtures.read_text())
    words = 0
    with b.adapter(shlex.split(args.native), args.upstream.resolve()) as (proc, hello, _):
        assert hello["probes"]["density"] == 1
        for row in cases:
            rid = row["id"]
            frame, _ = b.pack(dict(id="stock-five-grid-" + str(rid), input=row["input"], blobs=[""]),
                              "density", rid)
            output, blobs = b.run_frame(proc, frame, rid)
            assert len(blobs) == 1, (rid, output)
            payload = blobs[0]
            assert len(payload) == row["bytes"] and hashlib.sha256(payload).hexdigest() == row["sha256"], rid
            words += len(payload) // 4
    assert len(cases) == 36 and words == 891648
    print(f"{len(cases)} native volumes, {words} raw f32 words")


if __name__ == "__main__":
    main()
