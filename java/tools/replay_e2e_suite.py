#!/usr/bin/env python3
"""Run the existing isolated Java TCP fixtures and report their actual outcomes."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import subprocess
import sys
import tempfile
import time


# These are standalone main classes, not production listener capabilities.
SUITE = {
    "login_configuration": ("calcite.wire.LoginConfigurationTest", False,
                            ["encrypted login", "configuration", "denial", "invalid integrity",
                             "premature finish", "unsolicited configuration replies"]),
    "play_and_failure": ("calcite.runtime.LoopbackPlayTranscriptTest", False,
                         ["bounded Play", "saved chunk crossing", "dig and placement",
                          "malformed acknowledgement", "EOF and owner shutdown"]),
    "reconnect": ("calcite.runtime.PlayerReconnectTest", False,
                  ["two peers", "authoritative pose persistence", "inventory isolation", "registry reentry"]),
    "saved_admission": ("calcite.world.SavedWorldTcpAdmissionTest", True,
                        ["saved-world admission", "missing terrain rejection", "verified identity"]),
    "saved_liveness": ("calcite.world.SavedPlayLivenessTest", True,
                       ["overdue keepalive", "wrong keepalive echo", "surviving peer isolation"]),
    "cold_restart": ("calcite.world.SavedWorldStopRestartTest", True,
                     ["two JVM generations", "drain before save", "player and terrain reopen"]),
}


def tree_hash(paths):
    """Hash classpath directory contents and their relative names in classpath order."""
    digest = hashlib.sha256()
    for index, root in enumerate(paths):
        if not root.is_dir():
            raise ValueError(f"classpath directory missing: {root}")
        digest.update(f"directory:{index}\0".encode())
        files = sorted((p for p in root.rglob("*") if p.is_file()),
                       key=lambda p: p.relative_to(root).as_posix())
        for path in files:
            name = path.relative_to(root).as_posix().encode("utf-8")
            digest.update(len(name).to_bytes(8, "big"))
            digest.update(name)
            file_hash = hashlib.sha256()
            with path.open("rb") as stream:
                for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                    file_hash.update(chunk)
            digest.update(file_hash.digest())
        digest.update(b"\0end-directory\0")
    return digest.hexdigest()


def classify(returncode, complete):
    return "passed" if returncode == 0 and complete else "skipped" if returncode == 77 else "failed"


def output_tail(stream):
    stream.seek(0, os.SEEK_END)
    stream.seek(max(0, stream.tell() - 16384))
    return stream.read()


def run_case(name, java, classpath, env, timeout):
    cls, needs_registry, coverage = SUITE[name]
    result = {"class": cls, "fixture_coverage": coverage}
    if needs_registry and not env.get("CALCITE_TEST_REGISTRY_SNAPSHOT"):
        return dict(result, status="skipped", reason="registry snapshot not configured")
    start = time.monotonic()
    with tempfile.TemporaryFile() as stdout, tempfile.TemporaryFile() as stderr:
        try:
            process = subprocess.run([java, "-ea", "-cp", classpath, cls], env=env,
                                     stdout=stdout, stderr=stderr, timeout=timeout)
            body = output_tail(stdout)
            complete = body.splitlines()[-1:] == [b"ok"]
            result.update(status=classify(process.returncode, complete), exit_code=process.returncode,
                          completion_marker=complete)
            if process.returncode == 0 and not complete:
                result["reason"] = "fixture ended without final ok on stdout"
        except subprocess.TimeoutExpired:
            result.update(status="timeout", reason=f"exceeded {timeout} seconds")
        except OSError as exc:
            result.update(status="error", reason=str(exc))
        output = output_tail(stdout)
        diagnostics = output_tail(stderr)
        if diagnostics:
            output += b"\n[stderr]\n" + diagnostics
        result["output_tail"] = output.decode("utf-8", errors="replace")
    result["seconds"] = round(time.monotonic() - start, 3)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--classes", type=Path, action="append", required=True,
                        help="Compiled class or resource directory, in classpath order; repeat as needed")
    parser.add_argument("--java", default="java")
    parser.add_argument("--registry-snapshot", type=Path)
    parser.add_argument("--case", choices=tuple(SUITE), action="append", dest="cases")
    parser.add_argument("--timeout", type=int, default=180)
    parser.add_argument("--report", type=Path, required=True)
    args = parser.parse_args()
    try:
        if args.timeout <= 0:
            raise ValueError("timeout must be positive")
        names = args.cases or list(SUITE)
        if len(names) != len(set(names)):
            raise ValueError("duplicate case selection")
        paths = [path.resolve() for path in args.classes]
        fingerprint = tree_hash(paths)
        env = dict(os.environ)
        if args.registry_snapshot is not None:
            env["CALCITE_TEST_REGISTRY_SNAPSHOT"] = str(args.registry_snapshot.resolve())
        registry = env.get("CALCITE_TEST_REGISTRY_SNAPSHOT")
        registry_hash = None
        if registry:
            registry_hash = hashlib.sha256(Path(registry).read_bytes()).hexdigest()
        report = {"schema_version": 1, "game_version": "26.4.1", "protocol": 779,
                  "platform": platform.platform(), "classpath_sha256": fingerprint,
                  "registry_snapshot_sha256": registry_hash, "cases": {}}
        for name in names:
            result = run_case(name, args.java, os.pathsep.join(map(str, paths)), env, args.timeout)
            report["cases"][name] = result
            print(f"{name}: {result['status']}", flush=True)
        report["all_selected_passed"] = all(r["status"] == "passed" for r in report["cases"].values())
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(json.dumps(report, indent=2, sort_keys=True) + "\n", encoding="utf-8")
        return 0 if report["all_selected_passed"] else 1
    except (OSError, ValueError) as exc:
        print(f"E2E suite error: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
