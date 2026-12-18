#!/usr/bin/env python3
"""Build a focused Calx animal growth probe from the pinned world/mob.calx.

Place stdout in src/rig/animal_growth_fixture.calx and run with calx.
The probe stands in for mob metadata and display reports; no world is needed.
"""
from pathlib import Path
import sys

source = (Path(sys.argv[1]) / "src/world/mob.calx").read_text()


def section(first, last, start=0):
    a = source.index(first, start)
    return source[a:source.index(last, a)]


def particle(first, last, effect, age_lock=False):
    text = section(first, last)
    if age_lock:
        text = text.replace("let locked = self.living.data.flag(AGE_LOCKED)", "let locked = self.locked")
    for a, b in [("self.living.body.", "self."), ("self.living.show(Shown.Particle", "report")]:
        text = text.replace(a, b)
    return text + f'    report({effect}, x, y, z)\n'


print("""module rig.animal_growth_fixture
import random.legacy.{LegacyRandom}

struct Animal {
    age: i32 = 0
    forced_age: i32 = 0
    forced_age_timer: i32 = 0
    age_lock_particles: i32 = 0
    in_love: i32 = 0
    locked: bool = false
    sniffer: bool = false
    persistence_required: bool = false
    width: f32 = 0.9f32
    height: f32 = 1.4f32
    x: f64 = 0.25
    y: f64 = 1.0
    z: f64 = 2.0
    random: LegacyRandom
}

fn report(effect: str, x: f64, y: f64, z: f64) {
    println("particle\t{effect}\t{x.to_bits()}\t{y.to_bits()}\t{z.to_bits()}")
}

impl Animal {
    fn set_age(mut self, n: i32) { self.age = n }
""")
print(section("    fn age_up_forced(mut self,", "    // `AgeableMob.ageUp(seconds, false)`"))
print("""
    fn feed_baby(mut self) {
""")
a = source.index("        let food = if self.species == TADPOLE")
print(section("                let ticks = -self.age", "                self.turtle_grown(heard)", a))
print("""
    }

    fn breed_done(mut self) {
""")
print(section("        self.set_age(6000)", "        var orb", source.index("    fn frog_bred")))
print("""
    }

    fn use_lock(mut self) {
        let locked = not self.locked
        self.locked = locked
""")
print(section("        let start = self.baby_start_age()", "        var out = Interaction", source.index("    fn age_lock("))
      .replace("self.baby_start_age()", "if self.sniffer { -48000 } else { -24000 }"))
print("""
    }

    fn step(mut self, alive: bool) {
        if self.forced_age_timer > 0 {
            if self.forced_age_timer % 4 == 0 {
""")
print(particle("                    let width = f64(self.living.body.width)", "                    self.living.show(Shown.Particle", '"happy"'))
print("""
            }
            self.forced_age_timer -= 1
        }
        if alive {
            if self.age < 0 and not self.locked {
                self.age += 1
            } else if self.age > 0 {
                self.age -= 1
            }
        }
        if self.age_lock_particles > 0 {
            if self.age_lock_particles % 2 == 0 {
""")
print(particle("                    let locked = self.living.data.flag(AGE_LOCKED)", "                    self.living.show(Shown.Particle",
               'if locked { "pause" } else { "reset" }', True))
print("""
            }
            self.age_lock_particles -= 1
        }
        if self.age != 0 { self.in_love = 0 }
""")
print(section("            if self.in_love > 0 {", "            if self.species == BEE {", source.index("            self.animal_step()"))
      .replace("self.living.body.random", "self.random"))
print("""
    }

    fn line(self, label: str) {
        println("{label}\t{self.age}\t{self.forced_age}\t{self.forced_age_timer}\t{self.in_love}\t{self.locked}\t{self.age_lock_particles}\t{self.persistence_required}")
    }
}

fn main() {
    var calf = Animal { age: -24000, random: LegacyRandom.new(148) }
    calf.feed_baby()
    calf.line("fed")
    calf.step(true)
    calf.line("fed-tick")
    calf.use_lock()
    calf.line("locked")
    calf.step(true)
    calf.line("locked-tick")

    var next = Animal { age: -193, locked: true, persistence_required: true, sniffer: true, random: LegacyRandom.new(149) }
    next.use_lock()
    next.line("unlocked")
    next.step(true)
    next.line("unlocked-tick")

    var ready = Animal { in_love: 600, random: LegacyRandom.new(150) }
    for _ in 0..10 { ready.step(true) }
    ready.line("love-tick")
    println("random\t{ready.random.next_int()}")
    ready.breed_done()
    ready.step(true)
    ready.line("cooldown")
    var baby = Animal { age: -1, in_love: 53, random: LegacyRandom.new(151) }
    baby.step(true)
    baby.line("grew")
}
""")
