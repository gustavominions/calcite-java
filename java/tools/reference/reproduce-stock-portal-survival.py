#!/usr/bin/env python3
"""Execute the native held-portal SHAPE_NETHER_PORTAL branch and actual PortalShape source."""
import hashlib,pathlib,subprocess,sys,tempfile
repo,compiler,jar=map(lambda s:pathlib.Path(s).resolve(),sys.argv[1:])
def pinned(path,sha):
    data=(repo/path).read_bytes()
    if hashlib.sha256(data).hexdigest()!=sha:raise ValueError("native source changed: "+path)
    return data.decode()
shapes=pinned("src/worldgen/shapes.calx","e08367f67d4dad924e072d30bb9cebc54717dd767e3d5af8b6b33f96bf92c2f5")
pinned("src/worldgen/portal_shape.calx","b6825109aa369cb5159829ec0cc10f6c23c04774503b75b30e248feccd95bce2")
branch=shapes.split("    if kind == SHAPE_NETHER_PORTAL {\n",1)[1].split("    if kind == SHAPE_FALLING {",1)[0].rsplit("    }",1)[0]
source="fn portal_shape(e:Env,r:Plot,state:u32,x:i32,y:i32,z:i32,d:i32,neighbour:u32)->u32!Thrown{\nlet Env{facts:f,..}=e\nlet block=f.block(state)\n"+branch+"}\n"
template=pathlib.Path(__file__).with_name("stock_portal_survival_fixture.calx").read_text()
program=template.replace("// source body inserted by reproduction script",source).encode()
with tempfile.TemporaryDirectory(prefix="native-stock-portal-survival-") as temp:
    exe=pathlib.Path(temp)/"fixture"
    subprocess.run([str(compiler),"build","--stdin","src/test/stock_portal_survival_fixture.calx","-o",str(exe)],cwd=repo,input=program,stdout=sys.stderr,check=True)
    subprocess.run([str(exe),str(jar)],cwd=repo,check=True)
