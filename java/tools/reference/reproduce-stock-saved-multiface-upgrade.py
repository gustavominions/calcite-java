#!/usr/bin/env python3
"""Run the original native UpgradeData traversal, fixers and update_or_destroy in a healthy dry retained multiface fixture."""
import hashlib,pathlib,re,subprocess,sys,tempfile
repo,compiler,jar=map(lambda s:pathlib.Path(s).resolve(),sys.argv[1:])
def pinned(path,sha):
    data=(repo/path).read_bytes()
    if hashlib.sha256(data).hexdigest()!=sha:raise ValueError("native source changed: "+path)
    return data.decode()
def fn(src,name):return re.search(r"(?ms)^(?:pub )?fn "+name+r"\b.*?^\}",src).group()
upgrade=pinned("src/world/upgrade_data.calx","7e5ef087d375e9082eb9f6307c685197883e35a7f328d2cd306dc77e161f59e8")
level=pinned("src/world/block_level.calx","4ec40cac1ea42c6744cf49b977e43376b34af87382b762902ba7816386f85ef8")
pinned("src/worldgen/shapes.calx","e08367f67d4dad924e072d30bb9cebc54717dd767e3d5af8b6b33f96bf92c2f5")
pinned("src/worldgen/survive.calx","d366c4e170c19a6eb5e9828f3953df8a140bd339198a2487ccff2a91152f65f8")
pinned("src/worldgen/facts.calx","793c342a77d3de6efb7cac105940708d49793ba060add56a04b4cd08bdb356ec")
constants="\n".join(re.findall(r"(?m)^(?:pub )?const (?:UPGRADE_FLAGS|DEFAULT|KEPT|CHEST|STEM): i32 = \d+$",upgrade))
source=constants+"\n"+"\n".join(fn(upgrade,name) for name in ("kept_blocks","fixer_of","upgrade_chunk","upgrade_block","chest_joined","stem_attached"))+"\n"+fn(level,"update_or_destroy")
template=pathlib.Path(__file__).with_name("stock_saved_multiface_upgrade_fixture.calx.in").read_text()
program=template.replace("/* EXACT_UPGRADE_SOURCE */",source).encode()
with tempfile.TemporaryDirectory(prefix="native-stock-saved-multiface-upgrade-") as temp:
    exe=pathlib.Path(temp)/"fixture"
    subprocess.run([str(compiler),"build","--stdin","src/test/stock_saved_multiface_upgrade_fixture.calx","-o",str(exe)],cwd=repo,input=program,stdout=sys.stderr,check=True)
    subprocess.run([str(exe),str(jar)],cwd=repo,check=True)
