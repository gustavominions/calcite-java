#!/usr/bin/env python3
"""Extract a compact set of pinned 26.4.1 surface rules and their noise/biome inputs."""
import argparse
import gzip
import hashlib
import io
import json
from pathlib import Path
from zipfile import ZipFile

BUNDLE_SHA1 = "20079a472e74225dc17f924ae69eb7710b372f58"

SETTINGS = ("overworld", "large_biomes", "amplified", "caves", "floating_islands", "nether", "end")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bundle", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--pure-density", action="store_true",
                        help="also export the verified complete context-free stock density graph")
    args = parser.parse_args()
    with args.bundle.open("rb") as data:
        if hashlib.file_digest(data, "sha1").hexdigest() != BUNDLE_SHA1:
            raise ValueError("incorrect official bundle")
    with ZipFile(args.bundle) as outer, ZipFile(io.BytesIO(outer.read("META-INF/versions/26.4.1/server-26.4.1.jar"))) as z:
        root = "data/minecraft/worldgen/"
        def read(kind, name):
            return json.loads(z.read(f"{root}{kind}/{name}.json"))
        settings = {}
        for key in SETTINGS:
            d = read("noise_settings", key)
            settings[key] = [d["noise"]["min_y"], d["noise"]["height"], d["sea_level"],
                             d["legacy_random_source"], d["material_rule"]]
        rules, conditions, noises, biomes, densities = {}, {}, {}, {}, {}
        all_density = {}
        for path in sorted(z.namelist()):
            if not path.startswith(root) or not path.endswith(".json"):
                continue
            kind,k=path[len(root):-5].split("/",1)
            if kind=="material_rule":
                rules["minecraft:"+k]=read(kind,k)
            elif kind=="material_condition":
                conditions["minecraft:"+k]=read(kind,k)
            elif kind=="noise":
                d=read(kind,k)
                noises["minecraft:"+k]=[d.get("base_amplitude",1.0),d["base_octave"],d.get("octave_count",1),
                    d.get("normalize",True),d.get("amplitude_modifiers",[])]
            elif kind=="biome":
                d=read(kind,k)
                biomes["minecraft:"+k]=[d["temperature"],d.get("temperature_modifier","none")]
            elif kind=="density_function":
                if args.pure_density:
                    all_density["minecraft:"+k]=read(kind,k)
                elif "ore" in k or k=="y":
                    densities["minecraft:"+k]=read(kind,k)
        if args.pure_density:
            contextual={"minecraft:beardifier","minecraft:blend_alpha","minecraft:blend_offset","minecraft:blend_density"}
            memo={}
            def pure_name(name,visiting):
                if name in memo:
                    return memo[name]
                if name in visiting:
                    return False
                result=pure(all_density[name],visiting|{name})
                memo[name]=result
                return result
            def pure(value,visiting):
                if isinstance(value,str) and value in all_density:
                    return pure_name(value,visiting)
                if isinstance(value,dict):
                    return value.get("type") not in contextual and all(pure(v,visiting) for v in value.values())
                if isinstance(value,list):
                    return all(pure(v,visiting) for v in value)
                return True
            densities={name:value for name,value in all_density.items() if pure_name(name,set())}
        payload=json.dumps([settings,rules,conditions,noises,biomes,densities],ensure_ascii=True,separators=(",",":"))
        with args.output.open("wb") as dest, gzip.GzipFile(filename="", mode="wb", fileobj=dest, mtime=0) as out:
            out.write(payload.encode("ascii"))


if __name__=="__main__":
    main()
