"""Verify all 17 ordinary candle cake singleton loot tables from the pinned server bundle."""
import argparse, hashlib, io, json, zipfile
from pathlib import Path

def main():
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument("server_bundle",type=Path);args=ap.parse_args()
    colors=("","white_","orange_","magenta_","light_blue_","yellow_","lime_","pink_","gray_","light_gray_","cyan_","purple_","blue_","brown_","green_","red_","black_")
    with zipfile.ZipFile(args.server_bundle) as bundle:
        jar=next(n for n in bundle.namelist() if n.startswith("META-INF/versions/") and n.endswith(".jar"))
        with zipfile.ZipFile(io.BytesIO(bundle.read(jar))) as server:
            for color in colors:
                block=color+"candle_cake";item="minecraft:"+color+"candle";sequence="minecraft:blocks/"+block
                data=server.read("data/minecraft/loot_table/blocks/"+block+".json")
                assert json.loads(data)=={"type":"minecraft:block","pools":[{"entries":[{"type":"minecraft:item","name":item}],"rolls":1}],"random_sequence":sequence}
                print("minecraft:"+block+"\t"+item+"\t"+sequence+"\t"+hashlib.sha256(data).hexdigest())
if __name__=="__main__":main()
