#!/usr/bin/env python3
"""Compare persistent Java and pinned native Calcite on identical verified oracle inputs."""
import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import platform
import statistics
import struct
import subprocess
import sys
import time
from collections import defaultdict
from contextlib import contextmanager

sys.dont_write_bytecode = True

from score_oracle import UPSTREAM_SHA, VERSION, blob, digest, exact, exchange, read_cases


def checked(condition, message):
    if not condition:
        raise ValueError(message)


def pack(case, probe, request_id):
    bodies = [blob(b) for b in case.get("blobs", [])]
    header = json.dumps(dict(type="run", id=request_id, probe=probe, case=case["id"], input=case["input"],
                             blobs=list(map(len, bodies))), ensure_ascii=False, separators=(",", ":")).encode()
    return struct.pack(">I", len(header)) + header + b"".join(bodies), sum(map(len, bodies))


def run_frame(proc, frame, request_id):
    proc.stdin.write(frame)
    proc.stdin.flush()
    size, = struct.unpack(">I", exact(proc.stdout, 4))
    checked(0 < size <= 64 << 20, "invalid header length")
    h = json.loads(exact(proc.stdout, size))
    checked(h.get("type") == "result" and h.get("status") == "ok" and h.get("id") == request_id,
            f"invalid case result: {h!r}")
    lengths = h.get("blobs", [])
    checked(all(isinstance(n, int) and n >= 0 for n in lengths) and sum(lengths) <= 128 << 20,
            "invalid response blob lengths")
    return h["output"], [exact(proc.stdout, n) for n in lengths]


def linux_peak_kib(pid):
    try:
        for line in Path(f"/proc/{pid}/status").read_text().splitlines():
            if line.startswith("VmHWM:"):
                return int(line.split()[1])
    except OSError:
        pass
    return None


@contextmanager
def adapter(command, cwd):
    start = time.perf_counter_ns()
    p = subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE, cwd=cwd)
    try:
        hello, data = exchange(p, {"type": "hello", "protocol": 1})
        startup = time.perf_counter_ns() - start
        checked(hello.get("type") == "hello" and hello.get("game_version") == VERSION and not data,
                f"adapter did not announce Minecraft {VERSION}: {hello!r}")
        yield p, hello, startup
        bye, data = exchange(p, {"type": "bye"})
        checked(bye.get("type") == "bye" and not data and p.wait(timeout=8) == 0, "unclean adapter shutdown")
    finally:
        if p.poll() is None:
            p.kill()
            p.wait()


def workload(upstream, probes):
    case_id = 0
    records = []
    versions = {}
    for name in probes:
        expected = json.loads((upstream / "expected" / VERSION / f"{name}.json").read_text())
        versions[name] = expected["probe_version"]
        cases = read_cases(upstream, name)
        for ident, sha in expected["hashes"].items():
            version, case = cases[ident]
            checked(version == versions[name] and not case.get("unordered"), f"unsupported {name}/{ident}")
            if case.get("system", platform.system().lower()) != platform.system().lower():
                continue
            case_id += 1
            packet, n = pack(case, name, case_id)
            records.append((case_id, name, ident, sha, packet, n))
    checked(records, "no workload cases")
    return versions, records


def median_p95(values):
    return {"median": statistics.median(values), "p95": sorted(values)[math.ceil(0.95 * len(values)) - 1]}


def sample(command, cwd, versions, records, warmup, rounds):
    verified_sizes = []
    with adapter(command, cwd) as (proc, hello, startup):
        checked(all(hello["probes"].get(k) == v for k, v in versions.items()), "adapter probe versions differ")
        for rid, probe, ident, sha, packet, _ in records:
            output, data = run_frame(proc, packet, rid)
            actual = digest(output, data)
            checked(actual == sha, f"{probe}/{ident}: expected {sha}, got {actual}")
            verified_sizes.append(sum(map(len, data)))

        def sweep():
            total = 0
            for rid, _, _, _, packet, _ in records:
                _, data = run_frame(proc, packet, rid)
                total += sum(map(len, data))
            return total

        expected = sum(verified_sizes)
        for _ in range(warmup):
            checked(sweep() == expected, "output lengths changed during warmup")
        timings = []
        for _ in range(rounds):
            start = time.perf_counter_ns()
            received = sweep()
            timings.append(time.perf_counter_ns() - start)
            checked(received == expected, "output lengths changed during measurement")
        return {"startup_ms": startup / 1e6, "round_ms": [t / 1e6 for t in timings],
                "peak_rss_kib": linux_peak_kib(proc.pid), "about": hello.get("about", {}),
                "verified_response_payload_bytes": expected}


def parse_command(arg):
    label, sep, command = arg.partition("=")
    if not sep or not label:
        raise ValueError("expected LABEL=[JSON argv]")
    argv = json.loads(command)
    if not isinstance(argv, list) or not argv or any(not isinstance(x, str) for x in argv):
        raise ValueError("expected nonempty JSON array of command arguments")
    return label, argv


def main():
    g = argparse.ArgumentParser(description=__doc__)
    g.add_argument("--upstream", type=Path, required=True)
    g.add_argument("--classes", type=Path, default=Path("target/jdk-build/classes"))
    g.add_argument("--probe", action="append")
    g.add_argument("--adapter", action="append", default=[], help="Optional peers, LABEL=[JSON argv], run from pinned checkout")
    g.add_argument("--only", action="append", default=[], help="Run only these adapter labels")
    g.add_argument("--warmup", type=int, default=8, help="Untimed sweeps per process after hash validation")
    g.add_argument("--rounds", type=int, default=12, help="Measured sweeps per process")
    g.add_argument("--forks", type=int, default=3, help="Independent processes per adapter")
    g.add_argument("--report", type=Path)
    a = g.parse_args()
    checked(a.warmup >= 1 and a.rounds >= 1 and a.forks >= 1, "all timing counts must be positive")
    upstream = a.upstream.resolve()
    commit = subprocess.check_output(["git", "-C", upstream, "rev-parse", "HEAD"], text=True).strip()
    checked(commit == UPSTREAM_SHA, f"expected upstream {UPSTREAM_SHA}, got {commit}")
    probes = list(dict.fromkeys(a.probe or ["strictmath"]))
    versions, records = workload(upstream, probes)
    home = os.environ.get("JAVA_HOME")
    java = str(Path(home) / "bin" / "java") if home else "java"
    java_argv = [java, "-cp", str(a.classes.resolve()), "calcite.oracle.Main"]
    commands = dict([("java21", java_argv)] + [parse_command(x) for x in a.adapter])
    if a.only:
        checked(set(a.only) <= commands.keys(), "unknown adapter selector")
        commands = {name: argv for name, argv in commands.items() if name in a.only}
    report = {"upstream_sha": commit, "game_version": VERSION, "probes": versions, "cases_per_round": len(records),
              "request_payload_bytes_per_round": sum(record[-1] for record in records),
              "input_frame_stream_sha256": hashlib.sha256(b"".join(record[-2] for record in records)).hexdigest(),
              "platform": platform.platform(), "cpu_affinity": sorted(os.sched_getaffinity(0))
              if hasattr(os, "sched_getaffinity") else None, "parameters": {"warmup": a.warmup, "rounds": a.rounds,
              "forks": a.forks}, "measurements": {}}
    observations = defaultdict(list)
    for fork in range(a.forks):
        order = list(commands)[::1 if fork % 2 == 0 else -1]
        for label in order:
            observations[label].append(sample(commands[label], upstream, versions, records, a.warmup, a.rounds))
    print(f"Verified {len(records)} original {VERSION} cases per process ({', '.join(probes)}).")
    for label, rows in observations.items():
        startup = median_p95([r["startup_ms"] for r in rows])
        timings = median_p95([round_ms for r in rows for round_ms in r["round_ms"]])
        rss = [r["peak_rss_kib"] for r in rows if r["peak_rss_kib"] is not None]
        qs = 1000 * len(records) / timings["median"]
        print(f"{label}: {qs:.1f} cases/s; {timings['median']:.2f} ms median sweep "
              f"(p95 {timings['p95']:.2f}); {startup['median']:.2f} ms median cold hello; "
              f"{statistics.median(rss) / 1024:.1f} MiB median peak RSS" if rss else
              f"{label}: {qs:.1f} cases/s; cold hello {startup['median']:.2f} ms; RSS unavailable")
        report["measurements"][label] = {"argv": commands[label], "startup_ms": startup, "sweep_ms": timings,
                                         "cases_per_second": qs, "peak_rss_kib": rss, "processes": rows}
    if len(commands) == 1:
        print("Single implementation measured; no comparative result.")
    elif "java21" in commands:
        for label, stats in report["measurements"].items():
            if label != "java21":
                ratio = report["measurements"]["java21"]["cases_per_second"] / stats["cases_per_second"]
                print(f"Java / {label} throughput ratio: {ratio:.3f}x (oracle round trip only).")
    if a.report:
        a.report.write_text(json.dumps(report, indent=2) + "\n")


if __name__ == "__main__":
    main()
