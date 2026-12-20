#!/usr/bin/env python3
"""Build the JDK-only server and a deterministic, self-contained release ZIP."""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
STAMP = (2026, 1, 1, 0, 0, 0)
MANIFEST = b"Manifest-Version: 1.0\r\nMain-Class: calcite.ServerMain\r\n\r\n"


def digest(data):
    return hashlib.sha256(data).hexdigest()


def entries(directory):
    return sorted((p for p in directory.rglob("*") if p.is_file()),
                  key=lambda p: p.relative_to(directory).as_posix())


def add(z, name, data, executable=False):
    info = zipfile.ZipInfo(name, STAMP)
    info.create_system = 3
    info.external_attr = (0o100755 if executable else 0o100644) << 16
    info.compress_type = zipfile.ZIP_DEFLATED
    z.writestr(info, data, compresslevel=9)


def javac_path():
    home = os.environ.get("JAVA_HOME")
    if home:
        path = Path(home) / "bin" / ("javac.exe" if os.name == "nt" else "javac")
        if not path.is_file():
            raise ValueError("JAVA_HOME must point to a full JDK")
        return str(path)
    found = shutil.which("javac")
    if not found:
        raise ValueError("Install JDK 21 or set JAVA_HOME")
    return found


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, help="destination ZIP (default target/release/)")
    args = parser.parse_args()
    version = ET.parse(ROOT / "pom.xml").find("{*}version").text
    if not version or any(c not in "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789.-_" for c in version):
        raise ValueError("Unsafe project version")
    output = (args.output or ROOT / "target" / "release" / f"calcite-java-{version}.zip").resolve()
    sources = entries(ROOT / "src/main/java")
    resources = entries(ROOT / "src/main/resources")
    sources = [p for p in sources if p.suffix == ".java"]
    if not sources:
        raise ValueError("No Java sources")
    source_hash = hashlib.sha256()
    for p in sources + resources:
        name = p.relative_to(ROOT).as_posix().encode()
        source_hash.update(len(name).to_bytes(4, "big") + name)
        source_hash.update(hashlib.sha256(p.read_bytes()).digest())
    with tempfile.TemporaryDirectory(prefix="calcite-release-") as tmp:
        temp = Path(tmp)
        classes = temp / "classes"
        classes.mkdir()
        # javac argument files use quoted paths and escaped backslashes.
        argfile = temp / "sources.txt"
        argfile.write_text("\n".join('"' + str(p).replace("\\", "\\\\").replace('"', '\\"') + '"' for p in sources),
                           encoding="utf-8")
        compiler = javac_path()
        subprocess.run([compiler, "-J-Dfile.encoding=UTF-8", "--release", "21", "-encoding", "UTF-8",
                        "-d", str(classes), "@" + str(argfile)], check=True, cwd=ROOT)
        jar = temp / "calcite-java.jar"
        contents = {p.relative_to(classes).as_posix(): p for p in entries(classes)}
        for p in resources:
            name = p.relative_to(ROOT / "src/main/resources").as_posix()
            if name in contents or name.upper() == "META-INF/MANIFEST.MF":
                raise ValueError(f"Duplicate JAR entry: {name}")
            contents[name] = p
        with zipfile.ZipFile(jar, "w") as z:
            add(z, "META-INF/MANIFEST.MF", MANIFEST)
            for name, path in sorted(contents.items()):
                add(z, name, path.read_bytes())
        compiler_version = subprocess.run([compiler, "-version"], capture_output=True, text=True,
                                          check=True).stdout.strip()
        metadata = (f"version={version}\njava-release=21\ncompiler={compiler_version}\n"
                    f"source-sha256={source_hash.hexdigest()}\njar-sha256={digest(jar.read_bytes())}\n")
        files = {
            "calcite-java.jar": jar.read_bytes(),
            "build-info.properties": metadata.encode(),
            "start.sh": (ROOT / "release/start.sh").read_bytes(),
            "start.cmd": (ROOT / "release/start.cmd").read_bytes(),
            "diagnose.py": (ROOT / "tools/diagnose-release.py").read_bytes(),
            "server.properties": (ROOT / "release/server.properties").read_bytes(),
            "README.md": (ROOT / "release/README.md").read_bytes(),
            "LICENSE": (ROOT / "LICENSE").read_bytes(),
            "NOTICE.txt": (ROOT / "src/main/resources/META-INF/NOTICE-CALCITE-JAVA.txt").read_bytes(),
        }
        files["SHA256SUMS"] = "".join(f"{digest(data)}  {name}\n" for name, data in sorted(files.items())).encode()
        output.parent.mkdir(parents=True, exist_ok=True)
        # Write beside the destination so replacement remains atomic across filesystems.
        with tempfile.NamedTemporaryFile(dir=output.parent, suffix=".zip", delete=False) as f:
            pending = Path(f.name)
        try:
            with zipfile.ZipFile(pending, "w") as z:
                for name, data in sorted(files.items()):
                    add(z, name, data, executable=name == "start.sh")
            os.replace(pending, output)
        finally:
            pending.unlink(missing_ok=True)
    print(output)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        raise SystemExit(f"Release packaging failed: {error}")
