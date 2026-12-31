#!/usr/bin/env python3
"""Actual native ordinary item turn, centered full-floor and cold cuts."""
from pathlib import Path
import hashlib,sys
root,out=map(Path,sys.argv[1:])
def source(path,sha):
    raw=(root/path).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=sha:
        raise ValueError("native revision changed: "+path)
    return raw.decode()
source("src/world/body.calx","c8fa131fb9706a16ba07f4daa59a598940a16659c60b8d9724f4fa6f64106be2")
source("src/world/entities.calx","4dd82f942b64e4b3f8699b4f7b80ab0de3045f9ecd34eeecfe9c71a16df994dd")
source("src/world/item_entity.calx","067156fd4a4445bfa177f701f4c7fc130c58e0693001edd215ce8517f821d4f5")
base=source("java/tools/reference/stock_item_rest_fall_fixture.calx","393a4426afedcb8a550702f9d3a493fcb9cec194dab054932e37da32a5e91b14")
base=base[:base.index("fn row(")].replace("module test.stock_item_rest_fall_fixture","module test.stock_resting_item_fast")
out.write_text(base+Path(__file__).with_name("stock_resting_item_fast_fixture.calx.in").read_text())
