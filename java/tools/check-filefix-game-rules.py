#!/usr/bin/env python3
"""Check only the game-rule file projection of 12 sealed filefix cases."""
import argparse
import os
from pathlib import Path
import subprocess
import sys
import tempfile

sys.dont_write_bytecode = True
from parity_inventory import adapter, invoke, load_reference, require, verify_native_receipt
from score_oracle import digest, read_cases


CASES = (
    "hardcore-singleplayer-4772", "hardcore-singleplayer-4800", "hardcore-server-4800",
    "hardcore-no-rule-4800", "hardcore-no-rules-4800", "softcore-4800",
    "at-4899", "current-5023", "hardcore-half-4800", "hardcore-long-4800",
    "hardcore-rules-int-4800", "hardcore-rules-list-4800",
)
RULES = "data/minecraft/game_rules.dat"
MISSING = "INFO Missing file: /" + RULES


def row(proc, version, case, expected):
    cid = case["id"]
    status, output, blobs = invoke(proc, {"type": "run", "probe": "filefix", "id": cid,
                                        "input": case["input"]}, [])
    require(status == "ok" and "threw" not in output and not blobs, f"{cid}: native case failed: {output}")
    require(digest(output, blobs) == expected, f"{cid}: native output differs from sealed vanilla")
    require(version == 3, f"{cid}: unsupported sealed case version")
    before = {f["path"]: f["snbt"] for f in case["input"]["files"] if "snbt" in f}
    after = {f["path"]: f["snbt"] for f in output["tree"] if "snbt" in f}
    fields = (cid, before["level.dat"], before.get(RULES, "-"), after.get("world/"+RULES, "-"),
              MISSING.removeprefix("INFO ") if MISSING in output["lines"] else "-")
    require(all(not any(c in f for c in "\r\n\t") for f in fields), f"{cid}: invalid projection field")
    return "\t".join(fields)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for arg in ("upstream", "native", "native-receipt", "build"):
        parser.add_argument("--"+arg, required=True, type=Path)
    parser.add_argument("--java", default="java")
    args = parser.parse_args()
    upstream = args.upstream.resolve()
    manifest, expected, _, _ = load_reference(upstream)
    native = args.native.resolve()
    verify_native_receipt(args.native_receipt.resolve(), native, manifest)
    cases = read_cases(upstream, "filefix")
    build = args.build.resolve()
    cp = os.pathsep.join(str(build/name) for name in ("classes", "test-classes"))
    require((build/"test-classes/calcite/world/SavedGameRulesFileFixTest.class").is_file(),
            "build Java tests before checking the projection")

    with tempfile.TemporaryDirectory(prefix="calcite-filefix-game-rules-") as directory:
        work = Path(directory)
        fixture = work/"projection.tsv"
        with adapter([str(native)], work, "calcite") as (proc, hello):
            require(hello["probes"].get("filefix") == 3, "native adapter does not support filefix v3")
            rows = [row(proc, *cases[cid], expected["filefix"]["hashes"][cid]) for cid in CASES]
        fixture.write_text("\n".join(rows)+"\n", encoding="utf-8")
        subprocess.run([args.java, "-ea", "-cp", cp, "calcite.world.SavedGameRulesFileFixTest",
                        "--sealed-projection", str(fixture)], cwd=work, check=True)
    print(f"native filefix full output: {len(CASES)} sealed vanilla hashes; Java checks only the game-rule projection")


if __name__ == "__main__":
    main()
