#!/usr/bin/env python3
"""Extract the item tick's rest predicate with contact and speed supplied."""
from pathlib import Path
import sys

source = (Path(sys.argv[1]) / "src/world/item_entity.calx").read_text()
predicate = next(line.strip() for line in source.splitlines() if "self.body.tick_count + self.body.id) % 4" in line)
for old, new in (
    ("self.body.on_ground", "on_ground"), ("self.body.vx", "vx"), ("self.body.vz", "vz"),
    ("self.body.tick_count", "tick"), ("self.body.id", "id"),
):
    predicate = predicate.replace(old, new)
print("""module item_rest_fixture

fn rests(on_ground: bool, vx: f64, vz: f64, tick: i32, id: i32) -> bool {""")
print(f"    {predicate} return true }}")
print("""    return false
}

pub fn main() {
    for (id, contact, vx) in [(1, true, 0.0), (2, true, 0.0), (1, true, 0.5), (1, false, 0.0)] {
        var on_ground = false
        var result = String()
        for step in 1..9 {
            if rests(on_ground, vx, 0.0, step, id) {
                result.push('0')
            } else {
                result.push('1')
                on_ground = contact
            }
        }
        println(result)
    }
}
""")
