#!/usr/bin/env python3
"""Replay default-carver fixtures through the detached fresh-world entry point."""
import argparse
from collections import Counter
from contextlib import ExitStack, contextmanager
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import sys
import tempfile

sys.dont_write_bytecode = True
TOOLS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TOOLS))
from parity_inventory import MANIFEST, verify_native_receipt
from score_oracle import UPSTREAM_SHA, digest, exchange

WORLD_CHUNKS = 30_000_000 >> 4
CASE_NAME = re.compile(r"(?:[a-z_]+-(?:origin|near-[01]|far|seeds-\d+)|fixed-.+|checkerboard-\d+)")


def sha(data):
    return hashlib.sha256(data).hexdigest()


def classes_sha(root):
    # Include resources and relative names, independent of host path separators.
    h = hashlib.sha256()
    for path in sorted((p for p in root.rglob("*") if p.is_file()), key=lambda p: p.relative_to(root).as_posix()):
        name = path.relative_to(root).as_posix().encode("utf-8")
        h.update(len(name).to_bytes(4, "big"))
        h.update(name)
        h.update(hashlib.sha256(path.read_bytes()).digest())
    return h.hexdigest()


def sealed_file(upstream, path):
    # Read the commit object so a locally modified fixture cannot become a golden.
    return subprocess.check_output(["git", "-C", str(upstream), "show", f"{UPSTREAM_SHA}:{path}"])


def selected(case):
    args = case["input"]
    if not CASE_NAME.fullmatch(case["id"]) or set(args) != {"seed", "settings", "level", "source", "ops"}:
        return False
    return bool(args["ops"]) and all(
        len(op) == 3 and op[0] == "carve"
        and all(type(v) is int and -WORLD_CHUNKS + 8 <= v < WORLD_CHUNKS - 8 for v in op[1:])
        for op in args["ops"])


@contextmanager
def reference(name, command, cwd):
    with tempfile.TemporaryFile() as errors:
        proc = subprocess.Popen(command, cwd=cwd, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=errors)
        try:
            hello, blobs = exchange(proc, {"type": "hello", "protocol": 1})
            if (hello.get("adapter") != name or hello.get("game_version") != "26.4.1"
                    or hello.get("probes", {}).get("carvers") != 1 or blobs):
                raise ValueError(f"invalid {name} greeting: {hello}")
            yield proc
            bye, blobs = exchange(proc, {"type": "bye"})
            if bye.get("type") != "bye" or blobs or proc.wait(timeout=15):
                raise ValueError(f"{name} did not exit cleanly")
        except Exception:
            errors.seek(0, os.SEEK_END)
            errors.seek(max(0, errors.tell() - 4096))
            print(errors.read().decode(errors="replace"), file=sys.stderr)
            raise
        finally:
            if proc.poll() is None:
                proc.kill()
                proc.wait()
            proc.stdin.close()
            proc.stdout.close()


def main():
    p = argparse.ArgumentParser(description=__doc__)
    for name in ("upstream", "native", "receipt", "classes", "surface-assets", "carver-assets", "scratch"):
        p.add_argument("--" + name, type=Path, required=True)
    launch = p.add_mutually_exclusive_group(required=True)
    launch.add_argument("--vanilla", type=Path, help="executable launcher")
    launch.add_argument("--vanilla-command", help="JSON array of launcher arguments, for example java and its flags")
    launch.add_argument("--vanilla-command-file", type=Path, help="UTF-8 JSON file containing launcher arguments")
    p.add_argument("--report", type=Path, required=True)
    p.add_argument("--handoff", action="store_true", help="also inspect assembled blocks once per setting")
    a = p.parse_args()
    if subprocess.check_output(["git", "-C", str(a.upstream), "rev-parse", "HEAD"], text=True).strip() != UPSTREAM_SHA:
        raise ValueError("upstream must be the pinned checkout")
    if not verify_native_receipt(a.receipt, a.native, json.loads(MANIFEST.read_text(encoding="utf-8"))):
        raise ValueError("native receipt required")
    if a.vanilla:
        vanilla = [str(a.vanilla.resolve())]
    elif a.vanilla_command_file:
        vanilla = json.loads(a.vanilla_command_file.read_text(encoding="utf-8-sig"))
    else:
        vanilla = json.loads(a.vanilla_command)
    if not isinstance(vanilla, list) or not vanilla or not all(isinstance(v, str) and v for v in vanilla):
        raise ValueError("vanilla command must be a nonempty string array")
    cases = json.loads(sealed_file(a.upstream, "cases/carvers/generated.json"))["cases"]
    goldens = json.loads(sealed_file(a.upstream, "expected/26.4.1/carvers.json"))["hashes"]
    todo = [case for case in cases if selected(case)]
    if len(cases) != 227 or len(goldens) != len(cases) or not todo:
        raise ValueError("unexpected sealed carvers inventory")
    jdk = Path(os.environ["JAVA_HOME"]) / "bin" if os.environ.get("JAVA_HOME") else None
    suffix = ".exe" if os.name == "nt" else ""
    java = str(jdk / ("java" + suffix)) if jdk else shutil.which("java")
    javac = str(jdk / ("javac" + suffix)) if jdk else shutil.which("javac")
    if not java or not javac:
        raise ValueError("JDK 21 java and javac are required")
    a.scratch.mkdir(parents=True, exist_ok=True)
    rows, handoff_settings = [], set()
    totals = Counter()
    with tempfile.TemporaryDirectory(dir=a.scratch) as tmp:
        work = Path(tmp).resolve()
        classes = str(a.classes.resolve())
        subprocess.run([javac, "--release", "21", "-cp", classes, "-d", str(work),
                        str(TOOLS / "FreshTerrainSample.java")], check=True)
        # Recycle reference processes to bound long-lived allocator growth.
        for first in range(0, len(todo), 6):
            with ExitStack() as stack:
                streams = [
                    stack.enter_context(reference("calcite", [str(a.native.resolve())], a.upstream.resolve())),
                    stack.enter_context(reference("vanilla", vanilla, work)),
                ]
                for index, case in enumerate(todo[first:first + 6], first + 1):
                    key, args = case["id"], case["input"]
                    request = {"type": "run", "id": index, "case": key, "probe": "carvers", "input": args}
                    result = [exchange(stream, request) for stream in streams]
                    if any(h.get("status") != "ok" or h.get("output") != {} or len(b) != 1 for h, b in result):
                        raise ValueError(f"{key}: reference did not generate a chunk")
                    hashes = [digest(h["output"], b) for h, b in result]
                    casefile = work / "input.json"
                    casefile.write_text(json.dumps(args), encoding="utf-8")
                    handoff = a.handoff and args["settings"] not in handoff_settings
                    command = [java, "-cp", os.pathsep.join((str(work), classes)), "calcite.world.FreshTerrainSample",
                               str(casefile), str(a.surface_assets.resolve()), str(a.carver_assets.resolve())]
                    if handoff:
                        command.append("--handoff")
                        handoff_settings.add(args["settings"])
                    data = subprocess.check_output(command)
                    java_hash = digest({}, [data])
                    match = hashes[0] == hashes[1] == java_hash == goldens[key]
                    rows.append({"id": key, "settings": args["settings"], "chunks": len(args["ops"]),
                                 "native": hashes[0], "vanilla": hashes[1], "published": goldens[key],
                                 "java": java_hash, "handoff_checked": handoff, "match": match})
                    totals["match" if match else "mismatch"] += 1
                    print(f"{key}: {'exact' if match else 'MISMATCH'}", flush=True)
    report = {"source_commit": UPSTREAM_SHA, "native_sha256": sha(a.native.read_bytes()),
              "native_receipt_sha256": sha(a.receipt.read_bytes()), "platform": platform.platform(),
              "classes_sha256": classes_sha(a.classes.resolve()),
              "sample_sha256": sha((TOOLS / "FreshTerrainSample.java").read_bytes()),
              "java_launcher_sha256": sha(Path(java).read_bytes()),
              "vanilla_command_sha256": sha(json.dumps(vanilla, ensure_ascii=False).encode("utf-8")),
              "surface_sha256": sha(a.surface_assets.read_bytes()), "carver_sha256": sha(a.carver_assets.read_bytes()),
              "scope": "default carvers, structures disabled, bounded fresh columns", "totals": totals, "cases": rows}
    a.report.parent.mkdir(parents=True, exist_ok=True)
    a.report.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    if totals["mismatch"]:
        raise SystemExit(f"{totals['mismatch']} mismatches; see {a.report}")


if __name__ == "__main__":
    main()
