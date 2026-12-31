#!/usr/bin/env python3
"""Run the exact ordinary native mushroom density/walk source against stock facts."""
import hashlib,pathlib,re,subprocess,sys,tempfile
repo,compiler,jar=map(lambda s:pathlib.Path(s).resolve(),sys.argv[1:])
def pinned(path,sha):
    data=(repo/path).read_bytes()
    if hashlib.sha256(data).hexdigest()!=sha:raise ValueError("native source changed: "+path)
    return data.decode()
ticks=pinned("src/world/random_ticks.calx","7f7209b5f924acbba9e5b58c16b8c6f9c0ff9b2281fdfca1ca9c3c67513901ce")
pinned("src/worldgen/survive.calx","d366c4e170c19a6eb5e9828f3953df8a140bd339198a2487ccff2a91152f65f8")
def body(name):
    value=re.search(r"^fn "+name+r"\b.*?\n\}",ticks,re.M|re.S).group()
    return re.sub(r"<L: [^>]*>","",value).replace("level: mut L","level: mut Plot").replace("level: L","level: Plot")
template=pathlib.Path(__file__).with_name("stock_mushroom_walk_fixture.calx").read_text()
program=template.replace("// source bodies inserted by reproduction script",body("spread_mushroom")+"\n"+body("can_spread_mushroom")+"\n").encode()
with tempfile.TemporaryDirectory(prefix="native-stock-mushroom-walk-") as temp:
    exe=pathlib.Path(temp)/"fixture"
    subprocess.run([str(compiler),"build","--stdin","src/test/stock_mushroom_walk_fixture.calx","-o",str(exe)],cwd=repo,input=program,stdout=sys.stderr,check=True)
    subprocess.run([str(exe),str(jar)],cwd=repo,check=True)
