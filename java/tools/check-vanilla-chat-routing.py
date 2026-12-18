#!/usr/bin/env python3
"""Run the chat presentation filter and warning codec check against a local, verified Mojang bundle."""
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
    parser.add_argument("--ecj", type=Path, help="required when --jdk25 points to a JRE")
    here = Path(__file__).resolve().parent
    parser.add_argument("--build", type=Path, default=here.parent / "target/jdk-build")
    args = parser.parse_args()
    with args.bundle.open("rb") as bundle:
        if hashlib.file_digest(bundle, "sha256").hexdigest() != BUNDLE_SHA256:
            parser.error("unexpected official vanilla bundle SHA-256")
    java = args.jdk25.resolve() / "bin/java"
    javac = [java, "-jar", args.ecj.resolve(), "-21"] if args.ecj else [java.with_name("javac")]
    build = args.build.resolve()
    with tempfile.TemporaryDirectory(prefix="calcite-chat-routing-oracle-") as tmp:
        wd = Path(tmp)
        jars = wd / "jars"
        classes = wd / "classes"
        jars.mkdir()
        classes.mkdir()
        with zipfile.ZipFile(args.bundle) as bundle:
            for name in bundle.namelist():
                if name.startswith(("META-INF/libraries/", "META-INF/versions/")) and name.endswith(".jar"):
                    with (jars / Path(name).name).open("xb") as dest:
                        dest.write(bundle.read(name))
        vectors = wd / "chat-routing.bin"
        fixtures = os.pathsep.join(map(str, [build/"classes", build/"test-classes"]))
        subprocess.run([java, "-cp", fixtures, "calcite.wire.PlayChatPresentationTest", "--emit", vectors], cwd=wd, check=True)
        runtime = os.pathsep.join(map(str, [classes, build/"classes", *sorted(jars.glob("*.jar"))]))
        subprocess.run(javac + ["-proc:none","-cp",runtime,"-d",classes,here/"reference/ChatRoutingOracle.java"], cwd=wd, check=True)
        subprocess.run([java, "-Xmx768m", "-cp", runtime, "calcite.rig.vanilla.ChatRoutingOracle", vectors], cwd=wd, check=True)


if __name__ == "__main__":
    main()
