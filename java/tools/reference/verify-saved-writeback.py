#!/usr/bin/env python3
"""Independent native/vanilla re-read of two Java-emitted saved chunk fixtures."""
import argparse
import hashlib
import json
from pathlib import Path
import struct
import subprocess
import sys
import tempfile

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from score_oracle import UPSTREAM_SHA, exchange


def run_adapter(argv, name, upstream, fixtures):
    outcomes = {}
    with subprocess.Popen(argv, cwd=upstream, stdin=subprocess.PIPE, stdout=subprocess.PIPE) as proc:
        try:
            hello, blobs = exchange(proc, {"type": "hello", "protocol": 1})
            if (hello["adapter"] != name or hello["game_version"] != "26.4.1" or
                    hello["probes"].get("chunk_nbt") != 1 or blobs):
                raise ValueError("incorrect reference adapter")
            for i, (key, text) in enumerate(fixtures.items(), 1):
                reply, blobs = exchange(proc, {"type": "run", "id": i, "probe": "chunk_nbt",
                                               "case": key, "input": {"min_y": -64, "sections": 3, "snbt": text}})
                if reply.get("status") != "ok" or len(blobs) != 1 or reply.get("output") != {}:
                    raise ValueError(f"unexpected {key} reply: {reply!r}")
                raw, = blobs
                if raw[:5] != b"\0\0\0\0\1" or len(raw) < 9:
                    raise ValueError(f"{name} {key} did not parse without diagnostics: {raw[:250]!r}")
                length, = struct.unpack_from(">I",raw,5)
                if len(raw) != 9+length:
                    raise ValueError("invalid binary result length")
                outcomes[key] = raw[9:]
            bye, _ = exchange(proc, {"type": "bye"})
            if bye.get("type") != "bye" or proc.wait(timeout=10):
                raise ValueError("incorrect reference shutdown")
        finally:
            if proc.poll() is None:
                proc.kill()
    return outcomes


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--upstream", type=Path, required=True)
    p.add_argument("--native-adapter", type=Path, required=True)
    p.add_argument("--native-receipt", type=Path, required=True)
    p.add_argument("--vanilla-adapter", type=Path, required=True)
    p.add_argument("--classes", type=Path, required=True, help="Compiled classes directory; pass separately for main and tests",
                   action="append")
    p.add_argument("--java", default="java")
    p.add_argument("--javac", default="javac")
    args=p.parse_args()
    import os
    receipt=json.loads(args.native_receipt.read_text())
    native=args.native_adapter.resolve()
    upstream=subprocess.check_output(["git","-C",args.upstream,"rev-parse","HEAD"],text=True).strip()
    if (upstream!=UPSTREAM_SHA or receipt.get("source_commit")!=UPSTREAM_SHA or
            receipt.get("calx_commit")!="34c6db6258fa2dc92ddef2946e2702d3eb702c76" or not receipt.get("release") or
            hashlib.sha256(native.read_bytes()).hexdigest()!=receipt.get("binary_sha256")):
        raise ValueError("native toolchain receipt does not match")
    cp=os.pathsep.join(str(x.resolve()) for x in args.classes)
    helper=Path(__file__).resolve().parents[1]/"SavedChunkReferenceNbt.java"
    with tempfile.TemporaryDirectory() as directory:
        work=Path(directory)
        subprocess.run([args.javac,"--release","21","-cp",cp,"-d",work,helper],check=True)
        subprocess.run([args.java,"-ea","-cp",cp,"calcite.world.SavedWorldWritePlanTest","--emit",work],check=True)
        test=[args.java,"-cp",str(work)+os.pathsep+cp,"calcite.world.SavedChunkReferenceNbt"]
        inputs={key: subprocess.check_output([*test,"snbt",work/f"{key}.nbt"],text=True)
                for key in ("center","west")}
        original=run_adapter([str(native)],"calcite",args.upstream,inputs)
        vanilla=run_adapter([str(args.vanilla_adapter.resolve())],"vanilla",args.upstream,inputs)
        for key in inputs:
            for kind, report in (("native",original),("vanilla",vanilla)):
                result=work/f"{kind}-{key}.nbt"
                result.write_bytes(report[key])
                subprocess.run([*test,"compare",work/f"{key}.nbt",result],check=True)
            print(f"{key}: native/vanilla reserialized payloads "
                  f"{'identical' if original[key]==vanilla[key] else 'structurally compatible with distinct bytes'}; "
                  f"SHA-256 native={hashlib.sha256(original[key]).hexdigest()} "
                  f"vanilla={hashlib.sha256(vanilla[key]).hexdigest()}")


if __name__=="__main__":
    main()
