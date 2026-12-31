#!/usr/bin/env python3
"""Execute native retained-face vine shape with native static stock geometry."""
import hashlib,pathlib,re,subprocess,sys,tempfile
repo,compiler,jar=map(lambda s:pathlib.Path(s).resolve(),sys.argv[1:])
def pinned(path,sha):
    data=(repo/path).read_bytes()
    if hashlib.sha256(data).hexdigest()!=sha:raise ValueError("native source changed: "+path)
    return data.decode()
shapes=pinned("src/worldgen/shapes.calx","e08367f67d4dad924e072d30bb9cebc54717dd767e3d5af8b6b33f96bf92c2f5")
pinned("src/worldgen/survive.calx","d366c4e170c19a6eb5e9828f3953df8a140bd339198a2487ccff2a91152f65f8")
def body(name):
    return re.search(r"^fn "+name+r"\b.*?\n\}",shapes,re.M|re.S).group()
branch=shapes.split("    if kind == SHAPE_VINE {\n",1)[1].split("    if kind == SHAPE_",1)[0].rsplit("    }",1)[0]
source="fn vine_shape(f:Facts,r:Plot,state:u32,x:i32,y:i32,z:i32,d:i32)->u32!Thrown{\n"+branch+"}\n"
template=pathlib.Path(__file__).with_name("stock_vine_shape_fixture.calx").read_text()
program=template.replace("// source bodies inserted by reproduction script","\n".join(body(n)
    for n in ("vine_updated","vine_supported","vine_has_faces"))+"\n"+source).encode()
with tempfile.TemporaryDirectory(prefix="native-stock-vine-shape-") as temp:
    exe=pathlib.Path(temp)/"fixture"
    subprocess.run([str(compiler),"build","--stdin","src/test/stock_vine_shape_fixture.calx","-o",str(exe)],cwd=repo,input=program,stdout=sys.stderr,check=True)
    subprocess.run([str(exe),str(jar)],cwd=repo,check=True)
