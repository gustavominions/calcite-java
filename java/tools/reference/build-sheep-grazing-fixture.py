#!/usr/bin/env python3
"""Extract the original goal timer, wool flag and forced-age rule for an offline probe."""
from pathlib import Path
import sys

world = Path(sys.argv[1]) / "src/world"
mob = (world / "mob.calx").read_text()
goals = (world / "goals.calx").read_text()
get = lambda s, a, b: s[s.index(a):s.index(b, s.index(a))]
delay = get(goals, "pub fn reduced_tick_delay(", "\nfn opt_i32_sig")
eat = get(mob, "    fn eat_goal<", "\n    // Whether it's in a village")
growth = get(mob, "    fn age_up(mut self,", "\n    // A horse's")
wool = get(mob, "    fn ate<B:", "\n    /// Interactions").splitlines()[3].strip()
assert "wool & ~16" in wool
start = get(eat, "            g.tick = reduced_tick_delay(40)", "            self.living.show")
advance = get(eat, "            g.tick = if g.tick - 1", "                let (x, y, z)")
print("""module rig.sheep_grazing_fixture

struct Goal { tick: i32 = 0 }
struct Sheep {
    age: i32
    forced_age: i32
    locked: bool
    wool: i8 = -73i8
}

impl Sheep {
    fn set_age(mut self, n: i32) { self.age = n }
""")
print(growth)
print("""
    fn ate(mut self) {
        let wool = i32(self.wool)
""")
print("        self.wool = " + wool[wool.index("i8.wrap"):].removesuffix("))"))
print("""
        if self.age < 0 and not self.locked { self.age_up(60) }
    }
}
""")
print(delay)
print("""
fn duration(baby: bool) -> i32 {
    return reduced_tick_delay(if baby { 50 } else { 1000 })
}

fn graze(age: i32, forced_age: i32, locked: bool, grass: bool, plants: bool, griefs: bool, time: i32) {
    var g = Goal()
    var sheep = Sheep { age: age, forced_age: forced_age, locked: locked }
    var eat = false
    var offset = 0
    var change = 0
""")
print(start)
print("""
    for _ in 0..time {
""")
print(advance)
print("""
            eat = plants or grass
            offset = if plants or not grass { 0 } else { -1 }
            change = if not griefs { 0 } else if plants { 1 } else if grass { 2 } else { 0 }
            if eat { sheep.ate() }
        }
    }
    println("meal\t{age}\t{forced_age}\t{locked}\t{grass}\t{plants}\t{griefs}\t{time}\t{(g.tick)}\t{eat}\t{offset}\t{change}\t{sheep.wool}\t{sheep.age}")
}

fn main() {
    println("roll\t{duration(true)}\t{duration(false)}")
    graze(-1500, 0, false, true, true, true, 17)
    graze(-1500, 0, false, true, true, true, 18)
    graze(-1500, 0, false, true, true, true, 19)
    graze(-1500, 0, true, true, true, false, 18)
    graze(-1, 17, false, true, false, true, 18)
    graze(-1, 17, false, true, false, false, 18)
    graze(-1, 17, false, false, false, true, 18)
    graze(0, 0, false, true, false, true, 22)
}
""")
