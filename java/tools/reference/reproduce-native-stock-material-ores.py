#!/usr/bin/env python3
"""Check the actual pinned native density and surface probes for the stock ore receipts."""
import argparse
import gzip
import hashlib
import json
from pathlib import Path
import shlex
import struct
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import bench_oracle as b


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--upstream", type=Path, required=True)
    p.add_argument("--native", required=True)
    p.add_argument("--fixtures", type=Path, default=Path(__file__).resolve().parents[2] /
                   "src/test/resources/native-stock-material-ores")
    args = p.parse_args()
    rows = json.loads((args.fixtures / "cases.json").read_text())
    packed = bytearray()
    positive, raw = 0, 0
    with b.adapter(shlex.split(args.native), args.upstream.resolve()) as (proc, hello, _):
        assert hello["probes"]["density"] == hello["probes"]["surface"] == 1
        for row in rows:
            probe, rid = row["probe"], row["id"]
            case = dict(id="stock-ore-material-" + str(rid), input=row["input"],
                        blobs=[""] if probe == "density" else [])
            frame, _ = b.pack(case, probe, rid)
            output, blobs = b.run_frame(proc, frame, rid)
            assert len(blobs) == 1, (rid, output)
            data = blobs[0]
            assert len(data) == row["bytes"] and hashlib.sha256(data).hexdigest() == row["sha256"], rid
            if probe == "density":
                expected = struct.pack(">f", 0.7)
                negative = struct.pack(">f", -1.0)
                mask = bytearray(len(data) // 32)
                for i in range(len(data) // 4):
                    value = data[i * 4:i * 4 + 4]
                    if value == expected:
                        mask[i >> 3] |= 1 << (i & 7)
                        positive += 1
                    else:
                        assert value == negative, (rid, i)
                packed.extend(mask)
                raw += len(data) // 4
    assert gzip.decompress((args.fixtures / "raw-masks.bin.gz").read_bytes()) == packed
    print(f"{raw} exact native decisions, {positive} positive, {len(rows)} native frames")


if __name__ == "__main__":
    main()
