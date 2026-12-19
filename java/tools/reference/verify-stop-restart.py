#!/usr/bin/env python3
"""Compare native and Java reads of region files written by the TCP restart fixture."""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import sys
import tempfile

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from parity_inventory import adapter, invoke, load_reference, require, verify_native_receipt
from reference_profiles import add_reference_argument


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    add_reference_argument(parser)
    parser.add_argument("--upstream", type=Path, required=True)
    parser.add_argument("--native-adapter", type=Path, required=True)
    parser.add_argument("--native-receipt", type=Path, required=True)
    parser.add_argument("--classes", type=Path, action="append", required=True)
    parser.add_argument("--registry-snapshot", type=Path, required=True)
    home = os.environ.get("JAVA_HOME")
    parser.add_argument("--java", default=str(Path(home) / "bin" / "java") if home else "java")
    args = parser.parse_args()
    try:
        upstream = args.upstream.resolve()
        native = args.native_adapter.resolve()
        manifest, _, _, reference_hash = load_reference(upstream, args.reference)
        require(verify_native_receipt(args.native_receipt, native, manifest), "verified native receipt required")
        print(f"Reference {args.reference}: {manifest['source_commit']} (manifest sha256={reference_hash})")
        classpath = os.pathsep.join(str(path.resolve()) for path in args.classes)
        java = [args.java, "-cp", classpath]
        with tempfile.TemporaryDirectory() as temp:
            env = dict(os.environ, CALCITE_TEST_REGISTRY_SNAPSHOT=str(args.registry_snapshot.resolve()))
            subprocess.run([*java, "-ea", "calcite.world.SavedWorldStopRestartTest", "--emit-regions", temp],
                           env=env, timeout=120, check=True)
            with adapter([*java, "calcite.oracle.Main"], upstream, "calcite-java") as (jp, jh), \
                 adapter([native], upstream, "calcite") as (np, nh):
                require(jh["probes"].get("region") == nh["probes"].get("region") == 1, "region v1 required")
                for ident, x in enumerate((-1, 0), 1):
                    name = f"r.{x}.-1.mca"
                    frame = {"type": "run", "id": ident, "probe": "region", "case": name,
                             "input": {"ops": [["put", 0], ["open"], ["read", x % 32, 31]]}}
                    disk = [(Path(temp) / name).read_bytes()]
                    result = invoke(np, frame, disk)
                    require(result == invoke(jp, frame, disk), f"{name}: region read differs")
                    status, output, blobs = result
                    require(status == "ok" and output == {} and len(blobs) == 1, f"{name}: invalid region read")
                    raw, = blobs
                    # three diagnostic counts, read-success byte, then length and named-root nbt
                    require(raw[:13] == b"\0" * 12 + b"\x01" and raw[17:20] == b"\x0a\0\0"
                            and int.from_bytes(raw[13:17], "big") == len(raw) - 17,
                            f"{name}: expected saved NBT without diagnostics")
                    print(f"{name}: {len(raw) - 17} saved NBT bytes match; sha256={hashlib.sha256(raw[17:]).hexdigest()}")
        return 0
    except (OSError, ValueError, EOFError, KeyError, subprocess.SubprocessError) as exc:
        print(f"stop/restart reference error: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
