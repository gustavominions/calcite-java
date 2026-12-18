#!/usr/bin/env python3
"""Extract the ordinary newborn and parent save changes from pinned Calcite."""
from pathlib import Path
import sys

source = Path(sys.argv[1]) / "src/world"
mob = (source / "mob.calx").read_text()
body = (source / "body.calx").read_text()
living = (source / "living.calx").read_text()


def part(text, first, last, begin=0):
    a = text.index(first, begin)
    return text[a:text.index(last, a)]


def prop(text, key):
    start = text.index(f't.insert(String("{key}"),')
    return text[start:text.index("\n", start)]


print("""module rig.farm_birth_records_fixture
import nbt.tag.{Tag}

struct Animal {
    age: i32 = 0
    in_love: i32 = 0
    x: f64 = 0.0
    y: f64 = 0.0
    z: f64 = 0.0
    y_rot: f32 = 0.0f32
    x_rot: f32 = 0.0f32
}

impl Animal {
    fn set_age(mut self, n: i32) { self.age = n }
""")
print(part(mob, "    pub fn bred_again(", "\n    // `WaterAvoiding"))
print("""
    fn snap(mut self, x: f64, y: f64, z: f64, y_rot: f32, x_rot: f32) {
""")
print(part(living, "        self.body.x = x", "        self.body.xo = x", living.index("    pub fn snap_to("))
      .replace("self.body.", "self."))
print("""
    }

    fn clocks(self) -> Tag {
        var t = JavaHashMap<String, Tag>()
""")
print(prop(mob, "Age"))
print(prop(mob, "InLove"))
print("""
        return Tag.Compound(t)
    }

    fn transform(self) -> Tag {
        var t = JavaHashMap<String, Tag>()
""")
for key in ("Pos", "Rotation"):
    print(prop(body, key))
print("""
        return Tag.Compound(t)
    }
}

fn color(variant: i32, names: List<String>) -> Tag {
    var t = JavaHashMap<String, Tag>()
""")
color = part(mob, "            let brown = self.living.data.number(MOOSHROOM_TYPE)", "\n            self.put_kept")
print(color.replace("self.living.data.number(MOOSHROOM_TYPE)", "variant"))
print("""
    if variant >= 0 and usize.wrap(variant) < names.len() {
        let vn = names[usize.wrap(variant)].copy()
""")
print(prop(mob[mob.index("if let vn = self.variant_name_at(self.variant)"):], "variant"))
print("""
    }
    return Tag.Compound(t)
}

fn main() {
    var parent = Animal { age: 0, in_love: 592 }
    var partner = Animal { age: 0, in_love: 581 }
    var baby = Animal { y_rot: 24.0f32, x_rot: 14.0f32 }
    parent.bred_again()
    partner.bred_again()
""")
start_age = part(mob, "        return if self.species == SNIFFER { -48000 } else { -24000 }",
                 "\n    }").split("else { ")[1].split(" }")[0]
print("    let ordinary = " + start_age)
print("""
    baby.set_age(ordinary)
    baby.snap(-16.25, 64.5, 113.0, 0.0f32, 0.0f32)
    let p = parent.clocks()
    let k = partner.clocks()
    let a = baby.clocks()
    let pose = baby.transform()
    println("{p.to_snbt()}\t{k.to_snbt()}\t{a.to_snbt()}\t{pose.to_snbt()}")
    for i in [-1, 0, 1, 3] {
        let names: List<String> = [String("minecraft:temperate"), String("minecraft:warm"), String("minecraft:cold")]
        let types = color(i, names)
        println("{i}\t{types.to_snbt()}")
    }
}
""")
