#!/usr/bin/env python3
"""Verify clipped stock noise feature anchors with the actual pinned native rig."""
import argparse
import gzip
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
                        "src/test/resources/native-stock-feature-anchors")
    args = parser.parse_args()
    cases = json.loads((args.fixtures / "cases.json").read_text())
    total = 0
    with b.adapter(shlex.split(args.native), args.upstream.resolve()) as (proc, hello, _):
        assert hello["probes"]["features"] == 10
        for rid, case in enumerate(cases, 1):
            frame, _ = b.pack(case, "features", rid)
            output, blobs = b.run_frame(proc, frame, rid)
            assert len(blobs) == 1, (case["id"], output)
            data = blobs[0]
            assert len(data) == case["bytes"] and hashlib.sha256(data).hexdigest() == case["sha256"], case["id"]
            if case["id"] == "cohort-noise-anchors":
                assert data == gzip.decompress((args.fixtures / "cohort.bin.gz").read_bytes())
            total += len(data)
    assert len(cases) == 11 and total == 1210940
    print(f"{len(cases)} native features frames, {total} exact bytes")


if __name__ == "__main__":
    main()
