#!/usr/bin/env python3
"""Run the native ordinary ChorusFlowerBlock.randomTick source on stock facts."""
import hashlib,pathlib,re,subprocess,sys,tempfile
repo,compiler,jar=map(lambda s:pathlib.Path(s).resolve(),sys.argv[1:])
ticks=(repo/"src/world/random_ticks.calx").read_bytes()
if hashlib.sha256(ticks).hexdigest()!="7f7209b5f924acbba9e5b58c16b8c6f9c0ff9b2281fdfca1ca9c3c67513901ce":
    raise ValueError("native random tick source changed")
def body(name):
    value=re.search(r"^fn "+name+r"\b.*?\n\}",ticks.decode(),re.M|re.S).group()
    return re.sub(r"<L: [^>]*>","",value).replace("level: mut L","level: mut Plot").replace("level: L","level: Plot")
template=pathlib.Path(__file__).with_name("stock_chorus_flower_fixture.calx").read_text()
program=template.replace("// source bodies inserted by reproduction script","\n".join(body(name) for name in
    ("chorus_joined","chorus_room","grow_chorus_flower"))+"\n").encode()
with tempfile.TemporaryDirectory(prefix="native-stock-chorus-flower-") as temp:
    exe=pathlib.Path(temp)/"fixture"
    subprocess.run([str(compiler),"build","--stdin","src/test/stock_chorus_flower_fixture.calx","-o",str(exe)],cwd=repo,input=program,stdout=sys.stderr,check=True)
    subprocess.run([str(exe),str(jar)],cwd=repo,check=True)
