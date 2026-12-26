#!/usr/bin/env python3
"""Build the JDK-only server and a deterministic, self-contained release ZIP."""
import argparse
import datetime
import re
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



def release_tag(tag):
    """The native passive record's tag vocabulary, not a deployment request."""
    version = r"[0-9]+(?:\.[0-9]+){1,2}"
    date = r"[0-9]{4}-[0-9]{2}-[0-9]{2}(?:\.[0-9]+)?"
    return (tag == "nightly" or re.fullmatch(r"v(?:0|[1-9][0-9]{0,3})(?:\.(?:0|[1-9][0-9]{0,3})){2}", tag)
            or re.fullmatch(rf"nightly-(?:{date}|{version})", tag)
            or re.fullmatch(rf"{version}-{date}", tag))


def release_identity(inputs):
    """Only a clean, actually tagged Git build with a locally provable main base.
    No network lookup and no guessed tag/base from a version string or environment."""
    def git(*args):
        return subprocess.run(["git", "-C", str(ROOT), *args], check=True,
                              stdout=subprocess.PIPE, stderr=subprocess.DEVNULL).stdout
    try:
        if git("status", "--porcelain", "--untracked-files=normal"):
            return None
        top = Path(os.fsdecode(git("rev-parse", "--show-toplevel").strip())).resolve()
        tracked = set(git("ls-files", "-z", "--full-name").split(b"\0"))
        if any(os.fsencode(p.resolve().relative_to(top).as_posix()) not in tracked for p in inputs):
            return None
        commit = git("rev-parse", "HEAD").decode("ascii").strip()
        tags = [t for t in git("tag", "--points-at", "HEAD").decode("utf-8").splitlines()
                if release_tag(t)]
        if len(tags) != 1 or not re.fullmatch(r"[0-9a-f]{40}|[0-9a-f]{64}", commit):
            return None
        main = None
        for ref in ("refs/remotes/origin/main", "refs/heads/main"):
            try:
                git("show-ref", "--verify", ref)
                main = ref
                break
            except subprocess.CalledProcessError:
                pass
        if main is None:
            return None
        base_commit = git("merge-base", commit, main).decode("ascii").strip()
        seconds = int(git("show", "-s", "--format=%ct", base_commit).strip())
        base = datetime.datetime.fromtimestamp(seconds, datetime.timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z")
        stamp = f"{tags[0]}\n{base}\n{commit}\n".encode("utf-8")
        return (tags[0], base, commit, stamp) if len(stamp) <= 256 else None
    except (OSError, ValueError, UnicodeError, OverflowError, subprocess.CalledProcessError):
        return None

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
    identity = release_identity(sources + resources + [Path(__file__).resolve(), ROOT / "pom.xml"])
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
            if name in contents or name.upper() == "META-INF/MANIFEST.MF" or name == "META-INF/calcite-build.txt":
                raise ValueError(f"Duplicate JAR entry: {name}")
            contents[name] = p
        with zipfile.ZipFile(jar, "w") as z:
            add(z, "META-INF/MANIFEST.MF", MANIFEST)
            if identity is not None:
                add(z, "META-INF/calcite-build.txt", identity[3])
            for name, path in sorted(contents.items()):
                add(z, name, path.read_bytes())
        compiler_version = subprocess.run([compiler, "-version"], capture_output=True, text=True,
                                          check=True).stdout.strip()
        metadata = (f"version={version}\njava-release=21\ncompiler={compiler_version}\n"
                    f"source-sha256={source_hash.hexdigest()}\njar-sha256={digest(jar.read_bytes())}\n")
        if identity is not None:
            tag, base, commit, _ = identity
            metadata += f"release-tag={tag}\nrelease-base={base}\nrelease-commit={commit}\n"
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
