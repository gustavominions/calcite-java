#!/usr/bin/env python3
"""Execute actual pinned native NBT put_ints/put_longs with signed unaligned arrays."""
import hashlib,pathlib,subprocess,sys,tempfile
repo,compiler=map(lambda p:pathlib.Path(p).resolve(),sys.argv[1:])
source=repo/"src/nbt/tag.calx"
if hashlib.sha256(source.read_bytes()).hexdigest()!="e86479233f84fb8e774c6d56df3032b52b5c3fe651c4196704dad58bb3ce462a":raise ValueError("pinned native NBT source changed")
program=pathlib.Path(__file__).with_name("stock_packed_storage_arrays_fixture.calx").read_bytes()
with tempfile.TemporaryDirectory(prefix="native-stock-packed-storage-arrays-") as temp:
    exe=pathlib.Path(temp)/"fixture"
    subprocess.run([str(compiler),"build","--stdin","src/test/stock_packed_storage_arrays_fixture.calx","-o",str(exe)],cwd=repo,input=program,stdout=sys.stderr,check=True)
    subprocess.run([str(exe)],cwd=repo,check=True)
