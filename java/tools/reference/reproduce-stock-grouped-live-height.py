#!/usr/bin/env python3
"""Execute pinned native ordinary stock Chunk.set_block against authored tags."""
import hashlib,pathlib,subprocess,sys,tempfile
repo,compiler,jar=map(lambda p:pathlib.Path(p).resolve(),sys.argv[1:])
checks={repo/"src/world/chunk.calx":"3e29035eedf6b9950e981e9d87b1231a2fc87b458d7b2746c3e9322876d7de44",
        jar:"ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96"}
for path,want in checks.items():
    if hashlib.sha256(path.read_bytes()).hexdigest()!=want:raise ValueError("pinned input changed: "+str(path))
program=pathlib.Path(__file__).with_name("stock_grouped_live_height_fixture.calx").read_bytes()
with tempfile.TemporaryDirectory(prefix="native-stock-grouped-live-height-") as temp:
    exe=pathlib.Path(temp)/"fixture"
    subprocess.run([str(compiler),"build","--stdin","src/test/stock_grouped_live_height_fixture.calx","-o",str(exe)],cwd=repo,input=program,stdout=sys.stderr,check=True)
    subprocess.run([str(exe),str(jar)],cwd=repo,check=True)
