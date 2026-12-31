#!/usr/bin/env python3
"""Actual native Entities.piston_push and moving honey source."""
import hashlib,re,sys
from pathlib import Path
root,out=Path(sys.argv[1]),Path(sys.argv[2])
def source(path,sha):
    raw=(root/path).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=sha:
        raise ValueError("native revision changed: "+path)
    return raw.decode()
pistons=source("src/world/pistons.calx","5c2838cfab088021b09a02dd10b582ed261498d96d3d5cbcf0f76096ec1b13b4")
source("src/world/body.calx","c8fa131fb9706a16ba07f4daa59a598940a16659c60b8d9724f4fa6f64106be2")
source("src/world/entities.calx","4dd82f942b64e4b3f8699b4f7b80ab0de3045f9ecd34eeecfe9c71a16df994dd")
source("src/world/item_entity.calx","067156fd4a4445bfa177f701f4c7fc130c58e0693001edd215ce8517f821d4f5")
base=source("java/tools/reference/stock_item_rest_fall_fixture.calx","393a4426afedcb8a550702f9d3a493fcb9cec194dab054932e37da32a5e91b14")
# The previous actual ordinary-item fixture supplies the native traits,
# not a separate implementation of movement, item tick or source effects.
base=base[:base.index("fn row(")].replace("module test.stock_item_rest_fall_fixture","module test.stock_honey_piston_item")
base=base.replace("import server.counters.{Seeds}\n","").replace("LivingFacts,Warding,Shown","LivingFacts,Warding")
base=base.replace("import world.movement.{MovementStates}","import world.movement.{MovementStates,Mover}")
base=base.replace("import worldgen.facts.{Facts}",
"""import worldgen.facts.{Facts,DOWN,UP,opposite,direction_name}
import worldgen.survive.{facing_of}
import worldgen.interval.{Thrown}
import world.block_level.{MovingPiston,PistonPush}
import world.pistons.{moving_pieces,push_area,stuck_area,honey_carries,push_step}""")
fixture=Path(__file__).with_name("stock_honey_piston_item_fixture.calx.in").read_text()
ground,main=fixture.split("/* MAIN */")
base=re.sub(r"(?ms)^struct Air\{.*?^\}(?=\nimpl EntityTicking)",lambda _:ground.strip(),base)
helpers="\n".join(re.search(r"(?ms)^fn "+n+r"\b.*?^\}",pistons).group()
                  for n in ["is_base","movement_of","extended_progress","pushed"])
out.write_text(base+"\n"+helpers+"\n"+main)
