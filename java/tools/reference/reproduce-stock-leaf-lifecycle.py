#!/usr/bin/env python3
"""Compile the native local leaf shape and scheduled-tick branches."""
import hashlib,pathlib,subprocess,sys,tempfile
repo,compiler,jar=map(lambda s:pathlib.Path(s).resolve(),sys.argv[1:])
def pinned(path,sha):
    data=(repo/path).read_bytes()
    if hashlib.sha256(data).hexdigest()!=sha:raise ValueError("native source changed: "+path)
    return data.decode()
shapes=pinned("src/worldgen/shapes.calx","e08367f67d4dad924e072d30bb9cebc54717dd767e3d5af8b6b33f96bf92c2f5")
updates=pinned("src/world/block_updates.calx","9967b259c0c26d1e6ecb0a696807ef0aa193049fbb35ca4f6be22071dde17a77")
pinned("src/world/random_ticks.calx","7f7209b5f924acbba9e5b58c16b8c6f9c0ff9b2281fdfca1ca9c3c67513901ce")
shape=shapes.split("    if kind == SHAPE_LEAVES {\n",1)[1].split("    if kind == SHAPE_SNOWY {",1)[0].rsplit("    }",1)[0]
tick=updates.split('    if kind == "LeavesBlock" {\n',1)[1].split('    if kind == "LiquidBlock" {',1)[0].rsplit("    }",1)[0]
code="fn leaf_shape(e:Env,r:mut ShapeReceipt,state:u32,neighbour:u32,x:i32,y:i32,z:i32)->u32{\nlet Env{facts:f,..}=e\nlet block=f.block(state)\n"+shape+"}\n"
code+="fn leaf_tick(e:Env,level:Neighbors,state:u32,x:i32,y:i32,z:i32) ! Thrown{\nlet Env{facts:f,..}=e\n"+tick+"}\n"
template=pathlib.Path(__file__).with_name("stock_leaf_lifecycle_fixture.calx").read_text()
program=template.replace("// source bodies inserted by reproduction script",code).encode()
with tempfile.TemporaryDirectory(prefix="native-stock-leaves-") as temp:
    exe=pathlib.Path(temp)/"fixture"
    subprocess.run([str(compiler),"build","--stdin","src/test/stock_leaf_lifecycle_fixture.calx","-o",str(exe)],cwd=repo,input=program,stdout=sys.stderr,check=True)
    subprocess.run([str(exe),str(jar)],cwd=repo,check=True)
