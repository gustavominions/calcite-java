#!/usr/bin/env python3
"""Execute native selected bamboo sapling/stalk source, exact state reads and RNG."""
import hashlib,pathlib,re,subprocess,sys,tempfile
repo,compiler,jar=map(lambda s:pathlib.Path(s).resolve(),sys.argv[1:])
def pinned(path,sha):
    data=(repo/path).read_bytes()
    if hashlib.sha256(data).hexdigest()!=sha:raise ValueError("native source changed: "+path)
    return data.decode()
ticks=pinned("src/world/random_ticks.calx","7f7209b5f924acbba9e5b58c16b8c6f9c0ff9b2281fdfca1ca9c3c67513901ce")
natural=pinned("src/world/natural.calx","e4397f3e9a1329e41053d5ff376750a392a89238e7a7c0edffdee1186fe115c6")
def body(text,name):
    value=re.search(r"^(?:pub )?fn "+name+r"\b.*?\n\}",text,re.M|re.S).group()
    return re.sub(r"<L: [^>]*>","",value).replace("level: mut L","level: mut Plot").replace("level: L","level: Plot")
sapling=ticks.split("        } else if kind == BAMBOO_SAPLING {\n",1)[1].split("        } else if kind == BAMBOO {",1)[0]
source="fn grow_sapling(f:Facts,level:mut Plot,x:i32,y:i32,z:i32)!Thrown{\n"+sapling+"}\n"
source+="\n".join(body(ticks,n) for n in ("grow_bamboo","bamboo_grows"))+"\n"+body(natural,"raw_brightness")
brightness=natural.split("    fn raw_brightness_at_least(self, x: i32, y: i32, z: i32, sky_darken: i32, min: i32) -> bool {",1)[1].split("\n    }",1)[0]
template=pathlib.Path(__file__).with_name("stock_bamboo_source_fixture.calx").read_text()
program=template.replace("// source bodies inserted by reproduction script",source).replace(
    "// source brightness body inserted by reproduction script",
    "fn raw_brightness_at_least(self, x:i32,y:i32,z:i32,sky_darken:i32,min:i32)->bool{"+brightness+"\n}").encode()
with tempfile.TemporaryDirectory(prefix="native-stock-bamboo-source-") as temp:
    exe=pathlib.Path(temp)/"fixture"
    subprocess.run([str(compiler),"build","--stdin","src/test/stock_bamboo_source_fixture.calx","-o",str(exe)],cwd=repo,input=program,stdout=sys.stderr,check=True)
    subprocess.run([str(exe),str(jar)],cwd=repo,check=True)
