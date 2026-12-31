#!/usr/bin/env python3
"""Compile exact pinned local growth-speed and plant tick source bodies."""
import hashlib, pathlib, re, subprocess, sys, tempfile
repo, compiler, jar=map(lambda s:pathlib.Path(s).resolve(),sys.argv[1:])
def source(path,sha):
    data=(repo/path).read_bytes()
    if hashlib.sha256(data).hexdigest()!=sha:raise ValueError("native source changed: "+path)
    return data.decode()
def body(text,name,indent=""):
    return re.search(r"^"+indent+r"(?:pub )?fn "+name+r"\b.*?\n"+indent+r"\}",text,re.M|re.S).group()
def adapt(text):
    return re.sub(r"<L: [^>]*>","",text).replace("level: mut L","level: mut Plot").replace("level: L","level: Plot")
ticks=source("src/world/random_ticks.calx","7f7209b5f924acbba9e5b58c16b8c6f9c0ff9b2281fdfca1ca9c3c67513901ce")
natural=source("src/world/natural.calx","e4397f3e9a1329e41053d5ff376750a392a89238e7a7c0edffdee1186fe115c6")
functions="impl CropOwner {\n"+"\n".join(adapt(body(ticks,n,"    ")) for n in ["growth_speed","grow_crop","grow_stem","grow_pitcher"])+"\n}\n"
functions+=adapt(body(natural,"raw_brightness"))+"\n"+body(ticks,"growth_bound")+"\n"
template=pathlib.Path(__file__).with_name("stock_crop_growth_fixture.calx").read_text()
program=template.replace("// source bodies inserted by reproduction script",functions).encode()
with tempfile.TemporaryDirectory(prefix="native-stock-crop-growth-") as temp:
    exe=pathlib.Path(temp)/"fixture"
    subprocess.run([str(compiler),"build","--stdin","src/test/stock_crop_growth_fixture.calx","-o",str(exe)],cwd=repo,input=program,stdout=sys.stderr,check=True)
    subprocess.run([str(exe),str(jar)],cwd=repo,check=True)
