"""Read the actual stock occlusion tag from the pinned official server bundle.

Use alongside StockSavedVibrationOwnerTest --note-tags. No network or extracted
server archive is required. The caller supplies their verified local bundle.
"""
import argparse
import hashlib
import io
import json
import zipfile

BUNDLE = "ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96"
SERVER = "806f583879ef42ce53b9f2bc27d4af5334168e1d1a6ce39112cfa5c9421aca5f"


def emit(path):
    with open(path, "rb") as stream:
        assert hashlib.file_digest(stream, "sha256").hexdigest() == BUNDLE
        stream.seek(0)
        with zipfile.ZipFile(stream) as bundle:
            encoded = bundle.read("META-INF/versions/26.4.1/server-26.4.1.jar")
    assert hashlib.sha256(encoded).hexdigest() == SERVER
    with zipfile.ZipFile(io.BytesIO(encoded)) as jar:
        def values(key):
            return json.loads(jar.read(f"data/minecraft/tags/{key}.json"))["values"]
        assert values("block/occludes_vibration_signals") == ["#minecraft:wool"]
        assert {"minecraft:note_block_play","minecraft:block_open","minecraft:block_close","minecraft:block_deactivate","minecraft:block_change"} <= set(values("game_event/vibrations"))
        # Resolve the actual stock dampening set, including nested tags.
        def expand(name):
            result=set()
            for key in values("block/"+name.removeprefix("minecraft:")):
                result.update(expand(key[1:]) if key.startswith("#") else [key])
            return result
        dampening=expand("dampens_vibrations")
        assert not ({"minecraft:cauldron","minecraft:water_cauldron","minecraft:powder_snow_cauldron","minecraft:lava_cauldron"} & dampening)
        assert not any(name=="minecraft:candle" or name.endswith("_candle") for name in dampening)
        assert "minecraft:frosted_ice" not in dampening
        assert "minecraft:ice" not in dampening
        assert "minecraft:snow" not in dampening
        assert "minecraft:dried_ghast" not in dampening
        assert "minecraft:sweet_berry_bush" not in dampening
        assert "minecraft:dirt" not in dampening
        assert not ({"minecraft:open_eyeblossom","minecraft:closed_eyeblossom"} & dampening)
        assert "minecraft:block_destroy" in values("game_event/vibrations")
        assert "minecraft:block_activate" in values("game_event/vibrations")
        assert "minecraft:block_place" in values("game_event/vibrations")
        assert "minecraft:turtle_egg" not in dampening
        assert set(values("block/sand")) == {"minecraft:sand","minecraft:red_sand","minecraft:suspicious_sand"}
        hatch="minecraft:gameplay/turtle_egg_hatch_chance"
        day=json.loads(jar.read("data/minecraft/timeline/day.json"))
        assert day["tracks"][hatch] == {"ease":"constant","keyframes":[{"ticks":21062,"value":1.0},{"ticks":21905,"value":0.002}],"modifier":"maximum"}
        for name in jar.namelist():
            if name.startswith("data/minecraft/worldgen/biome/") and name.endswith(".json"):
                assert hatch not in json.loads(jar.read(name)).get("attributes",{})
        assert "minecraft:sniffer_egg" not in dampening
        assert values("block/sniffer_egg_hatch_boost") == ["minecraft:moss_block"]
        assert not ({"minecraft:dispenser","minecraft:dropper"} & dampening)
        assert not ({"minecraft:campfire","minecraft:soul_campfire"} & dampening)
        for key in sorted(values("block/wool")):
            print(key)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bundle")
    emit(parser.parse_args().bundle)
