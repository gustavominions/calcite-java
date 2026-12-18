#!/usr/bin/env python3
"""Verify the pinned native saved-signed-chat-control transcript against a checksum-verified local Mojang server."""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile

BUNDLE_SHA256 = "ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bundle", required=True, type=Path)
    parser.add_argument("--jdk25", required=True, type=Path)
    parser.add_argument("--ecj", type=Path, help="required only when --jdk25 is a JRE")
    args = parser.parse_args()
    with args.bundle.open("rb") as server:
        if hashlib.file_digest(server, "sha256").hexdigest() != BUNDLE_SHA256:
            parser.error("unexpected official vanilla bundle SHA-256")
    here = Path(__file__).resolve().parent
    fixture = here.parent / "src/test/resources/calcite/wire/saved-signed-chat-control-779.txt"
    java = args.jdk25.resolve() / "bin/java"
    javac = [java, "-jar", args.ecj.resolve(), "-21"] if args.ecj else [java.with_name("javac")]
    with tempfile.TemporaryDirectory(prefix="calcite-saved-signed-chat-control-oracle-") as scratch:
        wd = Path(scratch)
        jars = wd / "jars"
        classes = wd / "classes"
        jars.mkdir()
        classes.mkdir()
        with zipfile.ZipFile(args.bundle) as bundle:
            for name in bundle.namelist():
                if name.startswith(("META-INF/libraries/", "META-INF/versions/")) and name.endswith(".jar"):
                    with (jars / Path(name).name).open("xb") as dest:
                        dest.write(bundle.read(name))
        classpath = os.pathsep.join(map(str, [classes, *sorted(jars.glob("*.jar"))]))
        subprocess.run(javac + ["-proc:none", "-cp", classpath, "-d", classes,
                                here / "reference/SavedSignedChatControlOracle.java"], cwd=wd, check=True)
        subprocess.run([java, "-Xmx512m", "-cp", classpath, "calcite.rig.vanilla.SavedSignedChatControlOracle",
                        fixture], cwd=wd, check=True)


if __name__ == "__main__":
    main()
