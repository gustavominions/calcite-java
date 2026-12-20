#!/usr/bin/env python3
"""Extract pinned item-motion arithmetic with supplied fluid and contact."""
from pathlib import Path
import sys

source = (Path(sys.argv[1]) / "src/world/item_entity.calx").read_text()
fluid = source[source.index("    fn fluid_movement("):source.rindex("\n}")]
gravity = source[source.index("            self.body.vy = self.body.vy + -0.04"):]
gravity = gravity[:gravity.index("\n")]
damping = source[source.index("            let air = 0.98f32"):source.index("\n        let went =")]
damping = "\n".join(line for line in damping.splitlines() if "let (bx, by, bz)" not in line)
damping = damping.replace("m.friction(f.block(blocks.collision_state(bx, by, bz) ?? 0))", "friction")
assert "collision_state" not in damping

print("""module item_inertia_fixture
struct Motion { vx: f64, vy: f64, vz: f64, on_ground: bool }
struct Item { body: Motion }
impl Item {""")
print(fluid)
print("""    fn step(mut self, fluid: i32, friction: f32) {
        if fluid == 1 {
            self.fluid_movement(f64(0.99f32))
        } else if fluid == 2 {
            self.fluid_movement(f64(0.95f32))
        } else {""")
print(gravity)
print("        }")
print(damping[:damping.rindex("\n        }")])
print("""    }
}

pub fn main() {
    for (fluid, ground, vy, friction) in [
        (0, false, 0.0, 0.6f32),
        (1, false, 0.0, 0.6f32),
        (2, false, 0.0, 0.6f32),
        (1, false, f64(0.06f32), 0.6f32),
        (0, true, -0.05, 0.989f32),
        (0, true, 0.08, 0.8f32)
    ] {
        var item = Item { body: Motion { vx: 0.25, vy: vy, vz: -0.5, on_ground: ground } }
        item.step(fluid, friction)
        println("{item.body.vx.to_bits()} {item.body.vy.to_bits()} {item.body.vz.to_bits()}")
    }
}
""")
