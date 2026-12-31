#!/usr/bin/env python3
"""Execute only the native ordinary berry/wart/cocoa random-tick branches."""
import hashlib,pathlib,subprocess,sys,tempfile
repo,compiler,jar=map(lambda s:pathlib.Path(s).resolve(),sys.argv[1:])
def pinned(path,sha):
    data=(repo/path).read_bytes()
    if hashlib.sha256(data).hexdigest()!=sha:raise ValueError("native source changed: "+path)
    return data.decode()
ticks=pinned("src/world/random_ticks.calx","7f7209b5f924acbba9e5b58c16b8c6f9c0ff9b2281fdfca1ca9c3c67513901ce")
natural=pinned("src/world/natural.calx","e4397f3e9a1329e41053d5ff376750a392a89238e7a7c0edffdee1186fe115c6")
branches=ticks.split("        } else if kind == BERRY_BUSH {\n",1)[1].split("        } else if kind == CACTUS {",1)[0]
source="fn dry_age(f:Facts,kind:u8,level:mut Plot,state:u32,x:i32,y:i32,z:i32)!Thrown{\nif kind==BERRY_BUSH{\n"+branches+"}\n}\n"
brightness=natural.split("    fn raw_brightness_at_least(self, x: i32, y: i32, z: i32, sky_darken: i32, min: i32) -> bool {",1)[1].split("\n    }",1)[0]
template=pathlib.Path(__file__).with_name("stock_dry_age_fixture.calx").read_text()
program=template.replace("// source age bodies inserted by reproduction script",source).replace(
    "// source brightness body inserted by reproduction script",
    "fn raw_brightness_at_least(self, x:i32,y:i32,z:i32,sky_darken:i32,min:i32)->bool{"+brightness+"\n}").encode()
with tempfile.TemporaryDirectory(prefix="native-stock-dry-age-") as temp:
    exe=pathlib.Path(temp)/"fixture"
    subprocess.run([str(compiler),"build","--stdin","src/test/stock_dry_age_fixture.calx","-o",str(exe)],cwd=repo,input=program,stdout=sys.stderr,check=True)
    subprocess.run([str(exe),str(jar)],cwd=repo,check=True)
