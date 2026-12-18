#!/usr/bin/env python3
"""Extract the stock farm breeding rules for a focused Calx reference probe."""
from pathlib import Path
import sys

root = Path(sys.argv[1]) / "src/world"
mob = (root / "mob.calx").read_text()
goals = (root / "goals.calx").read_text()


def get(text, first, last, start=0):
    a = text.index(first, start)
    return text[a:text.index(last, a)]


print("""module rig.farm_breeding_fixture
import random.legacy.{LegacyRandom}

const COW: i32 = 0
const PIG: i32 = 1
const CHICKEN: i32 = 2
const MOOSHROOM: i32 = 3

struct Near {
    id: i32
    x: f64
    visibility: f64 = 1.0
    species: i32 = 0
    alive: bool = true
    in_love: bool = true
    panicking: bool = false
    intersects: bool = true
}
""")
print(get(goals, "pub fn reduced_tick_delay(", "\nfn opt_i32_sig"))
pick = mob.index("    fn free_partner(")
print("""
fn pick(nearby: List<Near>) -> i32? {
    var best = f64.MAX
    var found: i32? = none
    for k in nearby {
        let kind = k.species == COW
""")
print(get(mob, "            if not kind or not k.alive", "            if self.equine()", pick))
print("""
        if not k.intersects { continue }
        let d = k.x * k.x
""")
print(get(mob, "            let within = (8.0 * k.visibility)", "\n    }", pick))
print("}")
breed = mob.index("    fn breed(mut self,")
select = get(mob, "        if s == COW or s == PIG", "        } else if s == RABBIT", breed)
mutation = get(mob, "        } else if s == MOOSHROOM", "        // A horse's,", breed)
xp = get(mob, "        var orb = 0", "        let (x, y, z, kind)", breed)
print("""
fn offspring(s: i32, seed: i64, parent_variant: i32, other: i32, drops: bool) {
    var random = LegacyRandom.new(seed)
    var variant = parent_variant
""")
print((select + mutation).replace(" or s == WOLF or s == CAT or s == FOX", "")
      .replace("self.living.body.random", "random").replace("k.variant", "other"))
print(xp.replace("self.mob_drops", "drops").replace("self.living.body.random", "random"))
print("""
    println("offspring\t{s}\t{seed}\t{parent_variant}\t{other}\t{drops}\t{variant}\t{orb}\t{random.next_int()}")
}
""")
goal = mob.index("    fn breed_goal<")
print("""
struct Breed { love_time: i32 = 0 }

fn approaching(switch_at: i32, steps: i32) {
    var g = Breed()
    var birth = 0
    for i in 1..=steps {
        let x = if i < switch_at { 3.0 } else { 2.999 }
""")
print(get(mob, "            g.love_time += 1", "                self.breed(k, heard)", goal)
      .replace("self.distance_sqr_to(k.x, k.y, k.z)", "(x * x)"))
print("""
            birth = i
            break
        }
    }
    let k = Near { id: 9, x: 1.0 }
    let keep =""")
print(get(mob, "            return k.alive and k.in_love", "\n        }", goal).removeprefix("            return "))
print("""
    println("ticks\t{switch_at}\t{steps}\t{birth}\t{g.love_time}\t{keep}")
}

fn main() {
    let tied = pick([Near { id: 8, x: 0.1, panicking: true }, Near { id: 9, x: 0.1, species: PIG },
        Near { id: 10, x: 1.0, intersects: false }, Near { id: 11, x: 1.0, alive: false },
        Near { id: 12, x: 1.0, in_love: false }, Near { id: 13, x: 2.01, visibility: 0.1 },
        Near { id: 14, x: 2.0, visibility: 0.1 }, Near { id: 15, x: -2.0 }]) ?? -1
    let far = pick([Near { id: 23, x: 8.1 }, Near { id: 24, x: 8.0 }]) ?? -1
    println("selection\t{tied}\t{far}")
    approaching(1, 40)
    approaching(31, 45)
    approaching(90, 60)
    offspring(COW, 148, 0, 2, true)
    offspring(PIG, 150, 2, 1, false)
    offspring(CHICKEN, 5184, 1, 2, true)
    offspring(MOOSHROOM, 5184, 0, 0, true)
    offspring(MOOSHROOM, 5184, 1, 1, false)
    offspring(MOOSHROOM, 5184, 0, 1, true)
    offspring(MOOSHROOM, 148, 1, 1, true)
}
""")
