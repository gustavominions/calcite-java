#!/usr/bin/env python3
"""Emit ordinary orb entity-section tags using the pinned Calx save statements."""
from pathlib import Path
import sys

root = Path(sys.argv[1]) / "src"
body = (root / "world/body.calx").read_text()
body = body[body.index("    pub fn save_into("):]
orb = (root / "world/experience_orb.calx").read_text()
orb = orb[orb.index("    pub fn saved("):]
storage = (root / "storage/entities.calx").read_text()
storage = storage[storage.index("pub fn write_entities("):]
protocol = root / "protocol" / "ids.calx"
line = next(s for s in protocol.read_text().splitlines() if s.startswith("pub const DATA_VERSION:"))


def put(source, key):
    explicit = f'insert(String("{key}"), '
    start = source.index(explicit if explicit in source else f'insert("{key}", ')
    end = source.index("\n", start)
    return source[start:end]


print("""module rig.ordinary_orb_section_fixture
import nbt.tag.{Tag}
import world.uuids.{uuid_tag}
""")
print(line)
print("""
fn flag(value: bool) -> Tag { return Tag.Byte(if value { 1i8 } else { 0i8 }) }

struct Orb {
    x: f64 = -16.25
    y: f64 = 65.0
    z: f64 = 113.25
    vx: f64 = 0.125
    vy: f64 = -0.0625
    vz: f64 = 0.0
    y_rot: f32 = 34.0f32
    x_rot: f32 = 0.0f32
    fall: f64 = 0.0
    fire: i32 = 0
    air: i32 = 300
    on_ground: bool = false
    invulnerable: bool = false
    portal_cooldown: i32 = 0
    uuid: (i64, i64) = (8589934590, 17179869180)
    health: i32 = 5
    age: i32 = 5998
    value: i32 = 3
    count: i32 = 1
}

impl Orb {
    fn section(self, floating: bool) -> Tag {
        let kind = "minecraft:experience_orb"
        var t = JavaHashMap<String, Tag>()
""")
for key in ("id", "Pos", "Motion", "Rotation", "fall_distance", "Fire", "Air",
            "OnGround", "Invulnerable", "PortalCooldown", "UUID"):
    print("    t." + put(body, key))
print("    if floating { t." + put(body, "NoGravity") + " }")
for key in ("Health", "Age", "Value", "Count"):
    print("    t." + put(orb, key))
print("""
        let list: List<Tag> = [Tag.Compound(t)]
        var root = JavaHashMap<String, Tag>()
""")
for key in ("DataVersion", "Entities", "Position"):
    print("    root." + put(storage, key).replace("pos.x, pos.z", "-2, 7"))
print("""
        return Tag.Compound(root)
    }
}

fn main() {
    let orb = Orb()
    let ordinary = orb.section(false)
    let floating = orb.section(true)
    println("{ordinary.to_snbt()}")
    println("{floating.to_snbt()}")
}
""")
