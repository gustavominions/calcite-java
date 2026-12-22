#!/usr/bin/env python3
"""Gate identical production stock-generation save witnesses before timing anything."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import signal
import struct
import subprocess
import time

CLIENT_DATA_SHA256 = "d38a77207ccc22f26e8a0082645d3c3eb22eb1c876c671da98c19bcec373ed25"
AREAS = ("overworld", "the_nether", "the_end")
FIELDS = ("blocks", "biomes", "light", "heightmaps", "packet", "save_nbt")
EXPECTED = {(x, z) for x in range(62, 67) for z in range(-66, -61)}
READY = "full-lit"
SERVER_PROPERTIES = (
    "level-name=world\nlevel-type=minecraft\\:flat\nserver-ip=127.0.0.1\nserver-port=0\n"
    "online-mode=true\nenable-rcon=false\nenable-query=false\nspawn-monsters=false\n"
    "generate-structures=false\nview-distance=2\nsimulation-distance=2\n"
    "pause-when-empty-seconds=-1\n"
)


def positions(folder, *, strict):
    """Map Anvil headers to chunk coordinates; the Java witness reopens the actual payload."""
    found = set()
    for file in folder.glob("r.*.*.mca"):
        match = re.fullmatch(r"r\.(-?\d+)\.(-?\d+)\.mca", file.name)
        if match is None and not strict:
            continue
        if match is None or file.is_symlink() or not file.is_file():
            raise ValueError(f"invalid region file: {file}")
        rx, rz = map(int, match.groups())
        with file.open("rb") as stream:
            header = stream.read(4096)
        if len(header) != 4096:
            if strict:
                raise ValueError(f"incomplete Anvil header: {file}")
            continue
        found.update((rx * 32 + i % 32, rz * 32 + i // 32)
                     for i, loc in enumerate(struct.unpack(">1024I", header)) if loc)
    return found


def inventory(world):
    return {f"{realm}/{kind}": positions(folder_for(world, realm, kind), strict=True)
            for realm in AREAS for kind in ("region", "entities", "poi")}


def folder_for(world, realm, kind):
    return world / "dimensions" / "minecraft" / realm / kind


def parse_witness(body):
    result = {}
    for line in body.splitlines():
        x, z, status, *data = line.split("\t")
        pos = int(x), int(z)
        if pos in result or pos not in EXPECTED:
            raise ValueError(f"unexpected or repeated witness position {pos}")
        if status == READY:
            if len(data) != len(FIELDS) or any(not re.fullmatch(r"[0-9a-f]{64}", h) for h in data):
                raise ValueError(f"malformed ready witness at {pos}")
        elif status not in ("missing", "not-full", "unlit") or data:
            raise ValueError(f"unexpected witness status {status!r} at {pos}")
        result[pos] = (status, *data)
    if result.keys() != EXPECTED:
        raise ValueError("incomplete coordinate inventory")
    return result


def compare(left, right, before, afters, realm, clean):
    reasons = []
    passed = [pos for pos in sorted(EXPECTED) if left[pos][0] == right[pos][0] == READY]
    if len(passed) != len(EXPECTED):
        reasons.append(f"only {len(passed)}/{len(EXPECTED)} shared FULL lit chunks")
    fields = {field: [pos for pos in passed if left[pos][i] != right[pos][i]]
              for i, field in enumerate(FIELDS, start=1)}
    if any(fields.values()):
        reasons.append("same-target save payloads differ")
    expected_key = f"{realm}/region"
    changes = {}
    for name, after, stopped in zip(("java", "native"), afters, clean, strict=True):
        added = {key: sorted(after[key] - before[key]) for key in before}
        removed = {key: sorted(before[key] - after[key]) for key in before}
        changes[name] = {"added": added, "removed": removed}
        for key in before:
            # This fixture does not validate sidecar payloads; it requires there be none.
            if not key.endswith("/region") and (before[key] or after[key]):
                reasons.append(f"{name}: {key} sidecars are outside this fixture")
            if set(added[key]) != (EXPECTED if key == expected_key else set()) or removed[key]:
                reasons.append(f"{name}: unexpected slot footprint in {key}")
        if not stopped:
            reasons.append(f"{name}: clean shutdown not verified")
    return {"equivalent": not reasons, "reasons": reasons, "shared_full_lit": len(passed),
            "target_chunks": len(EXPECTED), "field_mismatches": fields, "slot_changes": changes}


def server_environment(directory):
    # Do not hand a spawned server credentials or JVM/discovery overrides from the shell.
    home, tmp = directory / "home", directory / "tmp"
    home.mkdir()
    tmp.mkdir()
    return {"PATH": os.defpath, "HOME": str(home), "TMPDIR": str(tmp), "LANG": "C.UTF-8"}


def start_server(name, args, fixture, root, java):
    directory = root / name
    directory.mkdir()
    world = directory / "world"
    shutil.copytree(fixture, world)
    (directory / "server.properties").write_text(SERVER_PROPERTIES, encoding="ascii")
    if name == "native":
        (directory / "eula.txt").write_text("eula=true\n", encoding="ascii")
        cache = directory / "cache"
        cache.mkdir()
        shutil.copyfile(args.client_data, cache / "vanilla-26.4.1.data")
        (directory / "calcite.properties").write_text("chunk-workers=1\nauto-update=off\nheartbeat=false\n",
                                                     encoding="ascii")
        cmd = [str(args.native), "--nogui"]
    else:
        cmd = java + ["calcite.ServerMain", "--play", "--world", str(world), "--assets", str(args.assets),
                      "--host", "127.0.0.1", "--port", "0"]

    log_path = directory / "server.log"
    with log_path.open("wb") as log:
        proc = subprocess.Popen(["taskset", "-c", str(args.cpu), *cmd], cwd=directory,
                                stdin=subprocess.PIPE, stdout=log, stderr=subprocess.STDOUT,
                                env=server_environment(directory), start_new_session=True)
        try:
            deadline = time.monotonic() + args.timeout
            while proc.poll() is None and time.monotonic() < deadline:
                if EXPECTED <= positions(folder_for(world, args.realm, "region"), strict=False):
                    break
                time.sleep(0.05)
            if proc.poll() is None:
                if name == "native":
                    try:
                        proc.stdin.write(b"stop\n")
                        proc.stdin.flush()
                    except BrokenPipeError:
                        pass
                else:
                    proc.send_signal(signal.SIGTERM)
            code = proc.wait(timeout=45)
        finally:
            if proc.poll() is None:
                os.killpg(proc.pid, signal.SIGKILL)
                proc.wait()
            proc.stdin.close()

    logs = log_path.read_bytes()
    clean = (code == 0 and b"Stopping server" in logs) if name == "native" else (
        code in (0, 143, -signal.SIGTERM) and b"Stopped after " in logs and b"Online server failed:" not in logs)
    cmd = java + ["StockProductionWitness", "witness", str(world), args.realm]
    witness = subprocess.check_output(["taskset", "-c", str(args.cpu), *cmd], text=True, timeout=90)
    (directory / "witness.tsv").write_text(witness, encoding="utf-8")
    return parse_witness(witness), inventory(world), clean, code


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java", type=Path, required=True, help="JDK 21+ Java executable")
    parser.add_argument("--classes", type=Path, action="append", required=True,
                        help="Repeat for the compiled harness and actual Calcite classes/resources")
    parser.add_argument("--assets", type=Path, required=True, help="local Calcite Java --play assets")
    parser.add_argument("--native", type=Path, required=True, help="full native server, not the rig adapter")
    parser.add_argument("--client-data", type=Path, required=True,
                        help="local pinned vanilla-26.4.1.data, not the whole game bundle")
    parser.add_argument("--java-commit", required=True)
    parser.add_argument("--native-commit", required=True, help="commit from a trusted native build receipt")
    parser.add_argument("--native-profile", choices=("release", "release-no-lto", "debug"), required=True)
    parser.add_argument("--realm", choices=("the_end", "overworld"), default="the_end")
    parser.add_argument("--cpu", type=int, required=True)
    parser.add_argument("--timeout", type=int, default=90, help="seconds to wait for each set of target slots")
    parser.add_argument("--out", type=Path, required=True, help="new output directory")
    parser.add_argument("--accept-eula", action="store_true", required=True,
                        help="confirm acceptance of the applicable Minecraft EULA")
    args = parser.parse_args()
    if args.timeout < 1 or args.cpu not in os.sched_getaffinity(0):
        parser.error("a positive timeout and available CPU are required")
    if any(not re.fullmatch(r"[0-9a-f]{40}", sha) for sha in (args.java_commit,args.native_commit)):
        parser.error("both build provenance commits must be full lowercase Git SHAs")
    args.java, args.assets, args.native, args.out = (p.resolve() for p in (
        args.java,args.assets,args.native,args.out))
    with args.client_data.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != CLIENT_DATA_SHA256:
            parser.error("native client data does not match the pinned SHA-256")
    if args.out.exists():
        parser.error("--out must be a new directory")
    args.out.mkdir()
    fixture = args.out / "fixture"
    java = [str(args.java), "-XX:-UsePerfData", "-XX:ActiveProcessorCount=1", "-Xmx512m", "-cp",
            os.pathsep.join(str(p.resolve()) for p in args.classes)]
    subprocess.run(["taskset", "-c", str(args.cpu), *java, "StockProductionWitness", "create",
                    str(fixture), str(args.assets), args.realm], check=True, timeout=120)
    before = inventory(fixture)
    if EXPECTED & before[f"{args.realm}/region"]:
        raise ValueError("target is not fresh in the common fixture")
    left, left_slots, clean_left, left_exit = start_server("java",args,fixture,args.out,java)
    right, right_slots, clean_right, right_exit = start_server("native",args,fixture,args.out,java)
    result = compare(left,right,before,(left_slots,right_slots),args.realm,(clean_left,clean_right))
    with args.native.open("rb") as stream:
        native_sha256 = hashlib.file_digest(stream, "sha256").hexdigest()
    result.update(java_commit_user_supplied=args.java_commit,native_commit_user_supplied=args.native_commit,
                  native_profile_user_supplied=args.native_profile,native_sha256=native_sha256,
                  realm=args.realm,seed=42,java_exit=left_exit,native_exit=right_exit,cpu=args.cpu)
    report = json.dumps(result,indent=2) + "\n"
    (args.out / "equivalence.json").write_text(report,encoding="utf-8")
    print(f"{result['shared_full_lit']}/{len(EXPECTED)} shared FULL lit chunks; "
          f"workload {'accepted' if result['equivalent'] else 'not equivalent'}")
    return 0 if result["equivalent"] else 2


if __name__ == "__main__":
    raise SystemExit(main())
