#!/usr/bin/env python3
"""Build the pinned upstream vanilla *probe* adapter, without launching a game server."""
import argparse
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import subprocess
from zipfile import ZipFile

from reference_profiles import VERSION, load_manifest, validate_checkout

PIN = "faf2c24c"
# Published Mojang 26.4.1 bundle SHA-256. Also verify the upstream SHA-1/size receipt.
BUNDLE_SHA256 = "ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96"


def check(ok, text):
    if not ok:
        raise ValueError(text)


def build(upstream, bundle, java_home, out):
    manifest, _ = load_manifest(PIN)
    commit = validate_checkout(upstream, manifest)
    receipt = json.loads((upstream / "oracle/versions.json").read_text())[VERSION]
    data = bundle.read_bytes()
    check(len(data) == receipt["size"] and hashlib.sha1(data).hexdigest() == receipt["sha1"]
          and hashlib.sha256(data).hexdigest() == BUNDLE_SHA256, "Vanilla bundle receipt mismatch")
    del data
    if out.exists() and any(out.iterdir()):
        raise ValueError("output directory must be empty")
    out.mkdir(parents=True, exist_ok=True)
    (out / "classes").mkdir()
    (out / "work").mkdir()
    files = []
    dependencies = {}
    with ZipFile(bundle) as jar:
        for group in ("versions", "libraries"):
            listing = jar.read(f"META-INF/{group}.list").decode("utf-8")
            for line in listing.splitlines():
                sha256, name, rel = line.split("\t")
                member = PurePosixPath(rel)
                check(not member.is_absolute() and ".." not in member.parts, "unsafe bundle path")
                if group == "versions":
                    check(name == VERSION, f"unexpected embedded version: {name}")
                blob = jar.read(f"META-INF/{group}/{rel}")
                check(hashlib.sha256(blob).hexdigest() == sha256, f"bundle dependency hash mismatch: {rel}")
                dest = out / group / rel
                dest.parent.mkdir(parents=True, exist_ok=True)
                with dest.open("xb") as file:
                    file.write(blob)
                files.append(dest)
                dependencies[dest.relative_to(out).as_posix()] = sha256

    vanilla = upstream / "oracle/vanilla-adapter"
    sources = sorted((vanilla / "src").rglob("*.java"))
    check(sources, "missing pinned adapter sources")
    # Neither the agent jar nor the server launcher is involved in benchmarks.
    cp = os.pathsep.join(map(str, files))
    suffix = ".exe" if os.name == "nt" else ""
    java = java_home / "bin" / f"java{suffix}"
    javac = java_home / "bin" / f"javac{suffix}"
    version = subprocess.check_output([javac, "-version"], text=True).strip()
    check(version.split()[1].split(".")[0] == "25", f"requires JDK 25, found {version}")
    subprocess.run([javac, "--release", "25", "-encoding", "UTF-8",
                    "-Xlint:all,-processing,-classfile,-deprecation,-serial", "-Werror",
                    "-cp", cp, "-d", out / "classes", *sources], check=True)
    argv = [str(java), "-XX:-OmitStackTraceInFastThrow",
            f"-Dlog4j2.configurationFile={vanilla / 'log4j2.xml'}",
            "-Dfile.encoding=UTF-8", "-cp", str(out / "classes") + os.pathsep + cp, "calcite.rig.vanilla.Main"]
    definition = {"adapter": "vanilla", "game_version": VERSION, "source_commit": commit,
                  "bundle_sha256": BUNDLE_SHA256, "javac": version, "dependencies": dependencies,
                  "argv": argv, "cwd": str(out / "work"),
                  "configs": {"strict-math": ["-XX:+UnlockDiagnosticVMOptions", "-XX:-UseLibmIntrinsic"]}}
    path = out / "adapter.json"
    path.write_text(json.dumps(definition, indent=2) + "\n")
    print(path)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ("upstream", "bundle", "java-home", "output"):
        parser.add_argument(f"--{flag}", type=Path, required=True)
    args = parser.parse_args()
    build(*(p.resolve() for p in (args.upstream, args.bundle, args.java_home, args.output)))
