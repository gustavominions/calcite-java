#!/usr/bin/env python3
"""Compare Java, pinned original Calcite and official Vanilla on chunk_nbt, separated by fixture axis."""
import argparse
from collections import Counter
from contextlib import ExitStack, contextmanager
import json
import os
from pathlib import Path
import struct
import subprocess
import tempfile

from score_oracle import UPSTREAM_SHA, digest, exchange


@contextmanager
def adapter(command, cwd):
    with tempfile.TemporaryFile() as stderr:
        proc = subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=stderr, cwd=cwd)
        try:
            hello, blobs = exchange(proc, {"type": "hello", "protocol": 1})
            if hello.get("game_version") != "26.4.1" or hello.get("probes", {}).get("chunk_nbt") != 1 or blobs:
                raise ValueError(f"Unexpected chunk_nbt adapter greeting: {hello!r}")
            yield proc
            bye, blobs = exchange(proc, {"type": "bye"})
            if bye.get("type") != "bye" or blobs or proc.wait(timeout=15) != 0:
                raise ValueError("Adapter did not exit normally")
        except Exception:
            stderr.seek(0, os.SEEK_END)
            stderr.seek(max(0, stderr.tell() - 4096))
            print(stderr.read().decode(errors="replace"))
            raise
        finally:
            if proc.poll() is None:
                proc.kill()
                proc.wait()
            proc.stdin.close()
            proc.stdout.close()


def outcome(blob):
    logs, = struct.unpack_from(">I", blob)
    at = 4
    for _ in range(logs):
        size, = struct.unpack_from(">I", blob, at + 1)
        at += 5 + size
    return ("absent", "written", "exception")[blob[at]]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--upstream", type=Path, required=True)
    parser.add_argument("--classes", type=Path, required=True)
    parser.add_argument("--native-adapter", type=Path, required=True)
    parser.add_argument("--vanilla-adapter", type=Path, required=True)
    parser.add_argument("--report", type=Path)
    cli = parser.parse_args()
    if subprocess.check_output(["git", "-C", cli.upstream, "rev-parse", "HEAD"], text=True).strip() != UPSTREAM_SHA:
        raise ValueError("Upstream fixture checkout is not pinned")
    java_home = os.environ.get("JAVA_HOME")
    java = str(Path(java_home) / "bin" / "java") if java_home else "java"
    published = json.loads((cli.upstream / "cases/chunk_nbt/generated.json").read_text())["cases"]
    goldens = json.loads((cli.upstream / "expected/26.4.1/chunk_nbt.json").read_text())["hashes"]
    modern_fixture = Path(__file__).resolve().parents[1] / "src/test/resources/calcite/oracle/chunk-nbt-modern-26.4.1.json"
    modern = json.loads(modern_fixture.read_text())["cases"]
    corrected = [{**case, "id": "lowercase-" + case["id"],
                  "input": {**case["input"], "snbt": case["input"]["snbt"].replace("Status:", "status:", 1)}}
                 for case in published]
    axes = {"published": published, "corrected_lowercase": corrected, "modern_current_version": modern}
    records = {}
    with ExitStack() as stack:
        native = stack.enter_context(adapter([str(cli.native_adapter.resolve())], cli.upstream))
        vanilla = stack.enter_context(adapter([str(cli.vanilla_adapter.resolve())], Path.cwd()))
        port = stack.enter_context(adapter([java, "-cp", str(cli.classes.resolve()), "calcite.oracle.Main"], Path.cwd()))
        for axis, cases in axes.items():
            rows = records[axis] = []
            for case in cases:
                request = dict(type="run", id=case["id"], probe="chunk_nbt", probe_version=1, input=case["input"])
                replies = [exchange(proc, request) for proc in (native, vanilla, port)]
                if any(h.get("status") != "ok" or len(b) != 1 for h, b in replies):
                    raise ValueError(f"Unexpected result for {case['id']}")
                outputs = [(h["output"], b) for h, b in replies]
                nh, vh, jh = (digest(value, blobs) for value, blobs in outputs)
                outcome_native = outcome(outputs[0][1][0])
                if axis == "published" and (vh != goldens[case["id"]] or outcome_native != "absent"):
                    raise ValueError(f"Legacy sealed fixture changed: {case['id']}")
                if axis == "modern_current_version" and (nh != case["native_sha256"] or vh != case["vanilla_sha256"]):
                    raise ValueError(f"Modern fixture independent reference changed: {case['id']}")
                rows.append(dict(id=case["id"], outcome=outcome_native, native_sha256=nh,
                                 vanilla_sha256=vh, java_sha256=jh, java_matches_native=outputs[2] == outputs[0],
                                 java_matches_vanilla=outputs[2] == outputs[1]))
            counts = dict(Counter(row["outcome"] for row in rows))
            nn = sum(row["java_matches_native"] for row in rows)
            nv = sum(row["java_matches_vanilla"] for row in rows)
            print(f"{axis}: native={nn}/{len(rows)}, vanilla={nv}/{len(rows)}, outcomes={counts}")
    if cli.report is not None:
        cli.report.write_text(json.dumps(records, indent=2) + "\n")
    if any(not row["java_matches_native"] for group in records.values() for row in group):
        raise SystemExit(1)
    if any(not row["java_matches_vanilla"] for axis in ("published", "corrected_lowercase") for row in records[axis]):
        raise SystemExit(1)


if __name__ == "__main__":
    main()
