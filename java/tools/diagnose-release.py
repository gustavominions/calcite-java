#!/usr/bin/env python3
"""Read-only checks for a Calcite Java distribution and local inputs."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import zipfile

ASSETS = (
    "registry-wire-779.bin", "surface.json.gz", "carvers.json.gz", "features.gz",
    "structures.json.gz", "server-26.4.1.jar", "recipe-properties.tsv",
    "stonecutter.tsv", "recipe-book.tsv",
)


def sha256(path):
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def main():
    root = Path(__file__).resolve().parent
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--world", type=Path, default=root / "world")
    parser.add_argument("--assets", type=Path, default=root / "assets")
    parser.add_argument("--distribution", type=Path, default=root)
    args = parser.parse_args()
    failures = []

    def fail(message):
        failures.append(message)
        print("FAIL", message, file=sys.stderr)

    home = os.environ.get("JAVA_HOME")
    java = str(Path(home) / "bin" / ("java.exe" if os.name == "nt" else "java")) if home else shutil.which("java")
    try:
        if not java:
            raise ValueError("java not found")
        result = subprocess.run([java, "-version"], capture_output=True, text=True, timeout=15, check=True)
        text = result.stderr + result.stdout
        match = re.search(r'(?:version\s+"|openjdk\s+)(\d+)', text)
        if not match or int(match.group(1)) < 21:
            raise ValueError("Java 21 or newer required: " + text.strip().split("\n")[0])
        print("OK Java", match.group(1))
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        fail(str(error))

    jar = args.distribution / "calcite-java.jar"
    try:
        with zipfile.ZipFile(jar) as archive:
            manifest = archive.read("META-INF/MANIFEST.MF").decode("utf-8")
            if "Main-Class: calcite.ServerMain" not in manifest or "calcite/ServerMain.class" not in archive.namelist():
                raise ValueError("server entry point missing")
        print("OK JAR", sha256(jar))
    except (OSError, KeyError, ValueError, zipfile.BadZipFile) as error:
        fail(f"JAR {jar}: {error}")

    sums = args.distribution / "SHA256SUMS"
    if sums.exists():
        try:
            for line in sums.read_text(encoding="utf-8").splitlines():
                expected, name = line.split("  ", 1)
                if not re.fullmatch(r"[0-9a-f]{64}", expected) or Path(name).name != name or "/" in name or "\\" in name:
                    raise ValueError("invalid checksum entry")
                if sha256(args.distribution / name) != expected:
                    fail("Checksum mismatch: " + name)
            print("Checked distribution checksums.")
        except (OSError, ValueError) as error:
            fail(f"Checksums: {error}")
    else:
        fail("Missing SHA256SUMS")

    for name in ASSETS:
        path = args.assets / name
        try:
            if not path.is_file() or path.stat().st_size == 0:
                raise ValueError("missing or empty")
            print("OK asset", name, sha256(path))
        except (OSError, ValueError) as error:
            fail(f"Asset {name}: {error}")
    level = args.world / "level.dat"
    try:
        if not level.is_file() or level.stat().st_size == 0:
            raise ValueError("missing or empty")
        print("OK world level.dat")
    except (OSError, ValueError) as error:
        fail(f"World {level}: {error}")
    print("Read-only presence checks complete. Run --check-world for world preflight.")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
