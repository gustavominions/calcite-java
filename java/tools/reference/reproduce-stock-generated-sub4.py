#!/usr/bin/env python3
"""Run the exact pinned native BlockContainer.from_4bit_direct and mutation/packing owner."""
import hashlib,pathlib,subprocess,sys,tempfile
repo,compiler=map(lambda s:pathlib.Path(s).resolve(),sys.argv[1:])
source=repo/"src/world/block_palette.calx"
if hashlib.sha256(source.read_bytes()).hexdigest()!="0e2530fad124f70c18b9a29501638f025b3d8923d6239a3bcbb69daa27787f7f":raise ValueError("native block palette changed")
program=pathlib.Path(__file__).with_name("stock_generated_sub4_fixture.calx").read_bytes()
with tempfile.TemporaryDirectory(prefix="native-stock-generated-sub4-") as temp:
    exe=pathlib.Path(temp)/"fixture"
    subprocess.run([str(compiler),"build","--stdin","src/test/stock_generated_sub4_fixture.calx","-o",str(exe)],cwd=repo,input=program,stdout=sys.stderr,check=True)
    subprocess.run([str(exe)],cwd=repo,check=True)
