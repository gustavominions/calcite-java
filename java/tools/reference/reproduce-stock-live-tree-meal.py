#!/usr/bin/env python3
"""Compile the pinned sapling bone meal target/draw/advanceTree source bodies
against a real native tree region and exact authored feature definitions."""
import gzip, hashlib, json, pathlib, re, subprocess, sys, tempfile, zipfile

repo, compiler, jar, facts = map(lambda s:pathlib.Path(s).resolve(),sys.argv[1:])
def pinned(file, sha):
    data=(repo/file).read_bytes()
    if hashlib.sha256(data).hexdigest()!=sha:raise ValueError("native source changed: "+file)
    return data.decode()
trees=pinned("src/world/trees.calx","12e2482c455545ad97a245cb0648c12b00222bfd2754b9d6f24ed0e9c20fb7f4")
meal=pinned("src/world/bone_meal.calx","1a24d54d3f371af3ed36c9642996088129cd17081907ba907281840f94ddbb5d")
features=pinned("src/worldgen/features.calx","6e9dabdd1a3f4f611bed25cb22719c7dfa56735e58c885c7c91c3ca3eafc547b")
def function(source,name):
    return re.search(r'(?m)^(?:(?:pub )?fn '+name+r'\b[^\n]*\{\n.*?^\})',source,re.M|re.S).group()
grower=trees[trees.index("struct Grower {"):trees.index("/// `TreeGrower.growTree`")]
grower=grower.replace("fn pick<R: RandomSource>(random: mut R,","fn pick(random: mut MealLevel,")
body=[]
for name in ["grow_tree","sapling_can_grow","two_by_two","remove_sapling","has_flowers","advance_tree"]:
    text=function(trees,name)
    text=re.sub(r'<L: [^>]*>','',text).replace("level: mut L","level: mut MealLevel").replace("level: L","level: MealLevel")
    body.append(text)
branch=meal.split('    if f.is_a(block, String("SaplingBlock")) {\n',1)[1].split('    if f.is_a(block, String("AzaleaBlock")) {',1)[0]
branch=branch.rsplit("    }",1)[0].replace("Meal.No","false").replace("Meal.Used","true")
source=grower+"\n"+"\n".join(body)+"\n"+function(meal,"tree_meal_success")+"\n"+function(features,"tree_base_height")+"\n"
source+="fn meal(f:Facts,level:mut MealLevel,state:u32,x:i32,y:i32,z:i32)->bool ! Thrown{\n"+branch+"\n}\n"
azalea=meal.split('    if f.is_a(block, String("AzaleaBlock")) {\n',1)[1].split('    if name == "minecraft:mangrove_leaves" {',1)[0]
azalea=azalea.rsplit("    }",1)[0].replace("Meal.No","false").replace("Meal.Used","true")
source+="fn azalea_meal(f:Facts,level:mut MealLevel,state:u32,x:i32,y:i32,z:i32)->bool ! Thrown{\n"+azalea+"\n}\n"
template=pathlib.Path(__file__).with_name("stock_live_tree_meal_fixture.calx").read_text()
program=template.replace("// source bodies inserted by reproduction script",source).encode()
raw=facts.read_bytes()
if hashlib.sha256(raw).hexdigest()!="7a35cb49b25da20239b9e54be7543bdf9cd90c3071ed205f8654cc082690bfe4":raise ValueError("feature facts mismatch")
payload=gzip.decompress(raw)
if hashlib.sha256(payload).hexdigest()!="53a645d5c8147f9e74b8c0c705148348831f7354616b36d190211a4f69a83da5":raise ValueError("feature contents mismatch")
catalog=json.loads(payload[8+37840*8:])
with tempfile.TemporaryDirectory(prefix="native-stock-meal-tree-") as temp:
    work=pathlib.Path(temp)
    with zipfile.ZipFile(work/"data.zip","w") as z:
        for key,config in catalog["feature"].items():
            if config.get("type")=="minecraft:tree":z.writestr("data/minecraft/worldgen/configured_feature/"+key.split(":")[1]+".json",json.dumps(config))
        for key,config in catalog["block_state_provider"].items():z.writestr("data/minecraft/worldgen/block_state_provider/"+key.split(":")[1]+".json",json.dumps(config))
    subprocess.run([str(compiler),"build","--stdin","src/test/stock_live_tree_meal_fixture.calx","-o",str(work/"fixture")],cwd=repo,input=program,stdout=sys.stderr,check=True)
    subprocess.run([str(work/"fixture"),str(jar),str(work/"data.zip")],cwd=repo,check=True)
