#!/usr/bin/env python3
"""Build a real tiny tagged Git package to test passive release metadata only."""
import hashlib
import io
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile
import sys

packager = Path(__file__).resolve().parents[1] / "package-release.py"
def run(cwd, *args, env=None):
    return subprocess.check_output(args, cwd=cwd, env=env, stderr=subprocess.DEVNULL).decode().strip()

def test(root):
    repo=root/"fixture"; java=repo/"java"; java.mkdir(parents=True)
    for name in ["tools","release","src/main/java/calcite","src/main/resources/META-INF"]:
        (java/name).mkdir(parents=True)
    shutil.copy(packager,java/"tools/package-release.py")
    # Package the actual runtime reader with its stamp, not an external classpath resource.
    own=java/"src/main/java/calcite/world"
    own.mkdir()
    shutil.copy(Path(__file__).resolve().parents[2]/"src/main/java/calcite/world/WorldBuildRecord.java",own)
    (java/"pom.xml").write_text("<project><version>0.1.0</version></project>")
    for name in ["release/start.sh","release/start.cmd","release/server.properties","release/README.md",
                 "tools/diagnose-release.py","LICENSE","src/main/resources/META-INF/NOTICE-CALCITE-JAVA.txt"]:
        (java/name).write_text("fixture\n")
    source=java/"src/main/java/calcite/ServerMain.java"
    source.write_text("package calcite; public class ServerMain { public static void main(String[] a){} }\n")
    run(repo,"git","init","-b","main")
    run(repo,"git","config","user.name","Fixture")
    run(repo,"git","config","user.email","fixture@example.invalid")
    run(repo,"git","add",".")
    base="2026-12-24T12:00:00Z"
    env=dict(os.environ,GIT_AUTHOR_DATE=base,GIT_COMMITTER_DATE=base)
    run(repo,"git","commit","-m","base",env=env)
    run(repo,"git","checkout","-b","java-port")
    source.write_text(source.read_text().replace("main(String[] a){}","main(String[] a){ int v=2; }"))
    run(repo,"git","add",".")
    date="2026-12-25T12:00:00Z"
    run(repo,"git","commit","-m","release source",env=dict(os.environ,GIT_AUTHOR_DATE=date,GIT_COMMITTER_DATE=date))
    run(repo,"git","tag","v0.1.0")
    commit=run(repo,"git","rev-parse","HEAD")
    def package(label,expected):
        output=root/(label+".zip")
        run(java,sys.executable,str(java/"tools/package-release.py"),"--output",str(output))
        with zipfile.ZipFile(output) as z:
            jar=z.read("calcite-java.jar")
            metadata=z.read("build-info.properties").decode()
            with zipfile.ZipFile(io.BytesIO(jar)) as inner:
                if expected:
                    assert inner.read("META-INF/calcite-build.txt")==f"v0.1.0\n{base}\n{commit}\n".encode()
                    assert all(s in metadata for s in [f"release-tag=v0.1.0\n",f"release-base={base}\n",f"release-commit={commit}\n"])
                    (root/"stamped.jar").write_bytes(jar)
                else:
                    assert "META-INF/calcite-build.txt" not in inner.namelist() and "release-tag=" not in metadata
            assert f"jar-sha256={hashlib.sha256(jar).hexdigest()}" in metadata
    package("stamped",True)
    # Dirty sources, an untagged checkout, and a non-native-shaped tag never claim release identity.
    source.write_text(source.read_text()+"// dirty\n")
    package("dirty",False)
    run(repo,"git","restore",str(source.relative_to(repo)))
    run(repo,"git","tag","-d","v0.1.0")
    package("dev",False)
    run(repo,"git","tag","perf-hot-paths")
    package("wrong-tag",False)
    print(f"real packager tests passed: {commit} {base}")
    if len(sys.argv)>1:
        shutil.copy(root/"stamped.jar",Path(sys.argv[1]))
with tempfile.TemporaryDirectory(prefix="java-build-stamp-") as tmp:
    test(Path(tmp))
