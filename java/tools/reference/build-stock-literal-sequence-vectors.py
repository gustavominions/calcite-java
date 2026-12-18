#!/usr/bin/env python3
"""Capture detached item text cases using the pinned original rig, not the JVM port."""
import json
from pathlib import Path
import sys

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
from parity_inventory import adapter, check_local_game_data, invoke, load_reference, verify_native_receipt


def label(value):
    return dict(id="paper", components={"custom_name": value})


def lore(*lines):
    return dict(id="paper", components={"lore": lines})


upstream, native, receipt = map(lambda p: Path(p).resolve(), sys.argv[1:])
manifest, *_ = load_reference(upstream)
if not verify_native_receipt(receipt, native, manifest) or not check_local_game_data(upstream, manifest)["present"]:
    raise RuntimeError("requires the original release adapter receipt and the local official bundle")
cases = {
    "siblings": ("json", label(["A", "B", ""])),
    "one": ("json", label(["only"])),
    "explicit": ("json", label({"text": "first", "extra": ["second"]})),
    "no-extra": ("json", label({"text": "empty siblings", "extra": []})),
    "snbt-siblings": ("snbt", '{id:paper,components:{custom_name:["a","b"]}}'),
    "boolean": ("json", label(True)),
    "empty": ("snbt", "{id:paper,components:{custom_name:[]}}"),
    "partial": ("snbt", '{id:paper,components:{custom_name:["a",5]}}'),
    "all-bad": ("json", label([5, False])),
    "lore-partial": ("json", lore("kept", 41)),
    "not-text": ("json", label({"text": 5})),
}
with adapter([str(native)], upstream, "calcite") as (process, _):
    sequence = 0
    for name, (form, value) in cases.items():
        value = json.dumps(value, ensure_ascii=False, separators=(",", ":")) if form == "json" else value
        for target in ("wire", "nbt", "hash"):
            sequence += 1
            request = dict(type="run", id=sequence, probe="items", case=name,
                           input=dict(**{"from": form}, to=target, value=value))
            status, output, blobs = invoke(process, request, [])
            if status != "ok" or len(blobs) > 1:
                raise RuntimeError((status, output))
            print(name, target, blobs[0].hex() if blobs else "-",
                  json.dumps(output, ensure_ascii=False, separators=(",", ":")), sep="\t")
