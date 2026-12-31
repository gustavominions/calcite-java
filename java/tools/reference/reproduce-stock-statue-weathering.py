#!/usr/bin/env python3
"""Compile the exact native statue weather and passive BE retention clauses."""
import hashlib,pathlib,subprocess,sys,tempfile
repo,compiler,jar=map(lambda s:pathlib.Path(s).resolve(),sys.argv[1:])
def pinned(path,sha):
    data=(repo/path).read_bytes()
    if hashlib.sha256(data).hexdigest()!=sha:raise ValueError("native source changed: "+path)
    return data.decode()
def extract(src,start,end):
    a=src.index(start);b=src.index(end,a+len(start));return src[a:b]
ticks=pinned("src/world/random_ticks.calx","7f7209b5f924acbba9e5b58c16b8c6f9c0ff9b2281fdfca1ca9c3c67513901ce")
level=pinned("src/server/level.calx","f1cd54a25c2978bafdefbcb638e5954f946d61ed2b3141df5188174f5cf8be26")
pinned("src/world/copper.calx","e0e4288d055b7bcdeb553b7a6149b3fbb954c8a74357e18cbd7b733d58b47dd3")
weather=extract(ticks,"fn weather<L:","\n// The block named")
keeps=extract(level,"fn keeps_block_entity(","\n// What a fresh block entity")
branch=ticks.split("        } else if kind == COPPER {\n",1)[1].split("        } else if kind == COPPER_DOOR {",1)[0]
template=pathlib.Path(__file__).with_name("stock_statue_weathering_fixture.calx.in").read_text()
program=template.replace("/* WEATHER_SOURCE */",weather).replace("/* KEEP_SOURCE */",keeps).replace("/* COPPER_SOURCE */",branch).encode()
with tempfile.TemporaryDirectory(prefix="native-stock-statue-weathering-") as temp:
    exe=pathlib.Path(temp)/"fixture"
    subprocess.run([str(compiler),"build","--stdin","src/test/stock_statue_weathering_fixture.calx","-o",str(exe)],cwd=repo,input=program,stdout=sys.stderr,check=True)
    subprocess.run([str(exe),str(jar)],cwd=repo,check=True)
