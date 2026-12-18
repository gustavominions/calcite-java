#!/usr/bin/env python3
"""Extract pinned Body save motion fields and open-air orb steps into a Calx probe."""
from pathlib import Path
import sys

root = Path(sys.argv[1]) / "src"
body = (root / "world/body.calx").read_text()
orb = (root / "world/experience_orb.calx").read_text()


def get(text, first, last, start=0):
    a = text.index(first, start)
    return text[a:text.index(last, a)]


print("""module rig.orb_motion_save_fixture
import nbt.tag.{Tag}

struct Motion {
    x: f64 = 0.0
    y: f64 = 0.0
    z: f64 = 0.0
    vx: f64 = 0.0
    vy: f64 = 0.0
    vz: f64 = 0.0
}

fn clamp(v: f64, lo: f64, hi: f64) -> f64 {
    return if v < lo { lo } else if v > hi { hi } else { v }
}
""")
print(get(body, 'fn doubles(tag:', '// The two angles'))
print("""
impl Motion {
    fn read(mut self, tag: JavaHashMap<String, Tag>) {
""")
start = body.index("    pub fn load_before_rotation")
print(get(body, "        let zero:", "        let level:", start))
print(get(body, "        let pos = doubles(tag", "        let angles =", start))
print(get(body, "        self.vx = if motion[0].abs()", "        if self.still", start))
print(get(body, "        self.x = clamp(pos[0]", "        if finite(f64(angles[0]))", start))
print("""
    }

    fn step(mut self) {
        let g = 0.03
""")
print(get(orb, "                self.body.vy = self.body.vy + -g", "\n            }")
      .replace("self.body.", "self."))
print("""
        self.x += self.vx
        self.y += self.vy
        self.z += self.vz
        let scale = f64(0.98f32)
""")
print(get(orb, "        self.body.vx = self.body.vx * scale", "        if self.body.vertical_below")
      .replace("self.body.", "self."))
print("""
    }

    fn row(self, name: str) {
        println("{name}\t{self.x.to_bits()}\t{self.y.to_bits()}\t{self.z.to_bits()}\t{self.vx.to_bits()}\t{self.vy.to_bits()}\t{self.vz.to_bits()}")
    }
}

fn main() {
    var valid = JavaHashMap<String, Tag>()
    valid.insert("Pos", Tag.List([Tag.Double(-16.25), Tag.Str(String("skip")), Tag.Int(65), Tag.Float(113.25f32), Tag.Int(8)]))
    valid.insert("Motion", Tag.List([Tag.Double(0.15), Tag.Double(-0.04), Tag.Double(0.005)]))
    var orb = Motion()
    orb.read(valid)
    orb.row("saved")
    orb.step()
    orb.row("step1")
    orb.step()
    orb.row("step2")

    var outer = JavaHashMap<String, Tag>()
    outer.insert("Pos", Tag.IntArray([40000000, -40000000, -40000000]))
    outer.insert("Motion", Tag.List([Tag.Double(10.0), Tag.Double(-10.25), Tag.Double(-0.0)]))
    orb.read(outer)
    orb.row("limited")

    var partial = JavaHashMap<String, Tag>()
    partial.insert("Pos", Tag.LongArray([1, 2]))
    partial.insert("Motion", Tag.ByteArray([1i8, -2i8, 3i8, 4i8]))
    orb.read(partial)
    orb.row("partial")
}
""")
