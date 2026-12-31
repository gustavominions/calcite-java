#!/usr/bin/env python3
"""Compile exact native local cactus/cane random tick and cactus support source."""
import hashlib,pathlib,re,subprocess,sys,tempfile
repo,compiler,jar=map(lambda s:pathlib.Path(s).resolve(),sys.argv[1:])
def pinned(path,sha):
    data=(repo/path).read_bytes()
    if hashlib.sha256(data).hexdigest()!=sha:raise ValueError("native source changed: "+path)
    return data.decode()
ticks=pinned("src/world/random_ticks.calx","7f7209b5f924acbba9e5b58c16b8c6f9c0ff9b2281fdfca1ca9c3c67513901ce")
survive=pinned("src/worldgen/survive.calx","d366c4e170c19a6eb5e9828f3953df8a140bd339198a2487ccff2a91152f65f8")
def body(name):
    value=re.search(r"^fn "+name+r"\b.*?\n\}",ticks,re.M|re.S).group()
    value=re.sub(r"<L: [^>]*>","",value).replace("level: mut L","level: mut Plot")
    return value.replace("level: mut Plot","level: Plot") if name=="grow_cane" else value
branch=survive.split("    if kind == SURVIVE_CACTUS {\n",1)[1].split("    if kind == SURVIVE_SUGAR_CANE {",1)[0].rsplit("    }",1)[0]
code="fn can_survive(e:Env,r:Plot,state:u32,x:i32,y:i32,z:i32)->bool ! Thrown{\nlet Env{facts:f,..}=e\nlet block=f.block(state)\n"+branch+"}\n"
code+="\n"+body("grow_cane")+"\n"+body("grow_cactus")+"\n"
template=pathlib.Path(__file__).with_name("stock_column_plant_fixture.calx").read_text()
program=template.replace("// source bodies inserted by reproduction script",code).encode()
with tempfile.TemporaryDirectory(prefix="native-stock-column-plant-") as temp:
    exe=pathlib.Path(temp)/"fixture"
    subprocess.run([str(compiler),"build","--stdin","src/test/stock_column_plant_fixture.calx","-o",str(exe)],cwd=repo,input=program,stdout=sys.stderr,check=True)
    subprocess.run([str(exe),str(jar)],cwd=repo,check=True)
