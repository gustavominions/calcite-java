#!/usr/bin/env python3
"""Run actual native Beardifier and material-controlled fill, or genuine fossil FULL/cold."""
import hashlib,pathlib,subprocess,sys,tempfile
mode=sys.argv[1]
if mode not in {"volume","full"}:raise ValueError("volume or full")
repo,compiler,jar=map(lambda p:pathlib.Path(p).resolve(),sys.argv[2:])
checks={repo/"src/worldgen/beardifier.calx":"efd969b93b56fd78f3b7abe6b835f11f4520541d9cd66cc06b60e7f993045e22",
        repo/"src/worldgen/terrain.calx":"1fbdaa2985886ef8d1c978b5844e3728e9056f0a7a0e6eb99d2b33959e00940b",
        jar:"ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96"}
if mode=="full":
    checks.update({repo/"src/worldgen/generator.calx":"0daebc74525b71ae7d4388ec07633a52607d7d97ad6f9115464ac81ccc20164a",
                   repo/"src/worldgen/scheduler.calx":"80fa8a0de794f9bc9756af17aada6b451894a3d8d3861214813b71ed7d7e1b26"})
for path,want in checks.items():
    if hashlib.sha256(path.read_bytes()).hexdigest()!=want:raise ValueError("pinned input changed: "+str(path))
name="stock_beard_"+mode+"_fixture.calx"
program=pathlib.Path(__file__).with_name(name).read_bytes()
with tempfile.TemporaryDirectory(prefix="native-stock-beard-"+mode+"-") as temp:
    exe=pathlib.Path(temp)/"fixture"
    subprocess.run([str(compiler),"build","--stdin","src/test/"+name,"-o",str(exe)],cwd=repo,input=program,stdout=sys.stderr,check=True)
    argv=[str(exe),str(jar)]
    if mode=="full":argv.append(str(pathlib.Path(temp)/"region"))
    subprocess.run(argv,cwd=repo,check=True)
