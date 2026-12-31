#!/usr/bin/env python3
"""Actual pinned native loot-table roll and named sequence packing."""
from pathlib import Path
import hashlib,sys
root,out=map(Path,sys.argv[1:])
def source(path,sha):
    raw=(root/path).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=sha:
        raise ValueError("native revision changed: "+path)
    return raw.decode()
source("src/world/loot.calx","d67edfd82a99a1c5178bf8dae324199d661a398eb7e5ca6e8cb2d939382ab215")
source("src/world/random_sequences.calx","d09f80bd573e86d604f20d2add7c9224306f7bf08c32bead2c79633e51c1cf1f")
base=source("java/src/test/resources/calcite/runtime/stock_loot_empty_level.calx","de9f5cc44cd718f02a1a014faf3772b514e7a83a3720eef96906e59b8fd1f181")
fixture=Path(__file__).with_name("stock_chicken_gift_fixture.calx.in").read_text()
head,body=fixture.split("/* MAIN */")
base=base.replace("module stock_loot_empty_level","module test.stock_chicken_gift")
base=base.replace("pub struct EmptyLevel {}",head.strip()+"\n\npub struct EmptyLevel {}")
out.write_text(base+"\n"+body)
