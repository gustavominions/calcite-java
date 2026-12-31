#!/usr/bin/env python3
"""Reproduce real tree feature journal from the pinned native sources and facts.
Usage: reproduce-stock-live-tree.py <checkout> <calx> <server jar> <features.gz>
Prints the raw TSV; use the same pinned compiler as the ordinary native fixture.
"""
import gzip, hashlib, json, pathlib, subprocess, sys, tempfile, zipfile

repo, compiler, jar, facts = map(lambda s: pathlib.Path(s).resolve(), sys.argv[1:])
raw=facts.read_bytes()
if hashlib.sha256(raw).hexdigest() != "7a35cb49b25da20239b9e54be7543bdf9cd90c3071ed205f8654cc082690bfe4":
    raise ValueError("not the authenticated 26.4.1 feature definitions")
payload=gzip.decompress(raw)
if hashlib.sha256(payload).hexdigest() != "53a645d5c8147f9e74b8c0c705148348831f7354616b36d190211a4f69a83da5":
    raise ValueError("feature content mismatch")
catalog=json.loads(payload[8+37840*8:])
fixture=pathlib.Path(__file__).with_name("stock_live_tree_fixture.calx")
# The native parser gets the exact verified authored tree and provider
# definitions, not reimplemented tree rules or hand-built state tables.
with tempfile.TemporaryDirectory(prefix="stock-live-tree-native-") as folder:
    tmp=pathlib.Path(folder)
    with zipfile.ZipFile(tmp/"tree-data.zip", "w") as archive:
        for key,cfg in catalog["feature"].items():
            if cfg.get("type")=="minecraft:tree":
                archive.writestr("data/minecraft/worldgen/configured_feature/"+key.split(":")[1]+".json",json.dumps(cfg))
        for key,cfg in catalog["block_state_provider"].items():
            archive.writestr("data/minecraft/worldgen/block_state_provider/"+key.split(":")[1]+".json",json.dumps(cfg))
    subprocess.run([str(compiler),"build","--stdin","src/test/stock_live_tree_fixture.calx","-o",str(tmp/"fixture")],
                   cwd=repo,input=fixture.read_bytes(),check=True,stdout=sys.stderr)
    subprocess.run([str(tmp/"fixture"),str(jar),str(tmp/"tree-data.zip")],cwd=repo,check=True)
