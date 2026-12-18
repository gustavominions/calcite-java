#!/usr/bin/env python3
"""Adapt only the pinned numeric regeneration tick and its active-effect save fields."""
from pathlib import Path
import sys

root = Path(sys.argv[1]) / "src/world"
effects = (root / "effects.calx").read_text()
player = (root / "player_effects.calx").read_text()


def part(text, first, last, start=0):
    a = text.index(first, start)
    return text[a:text.index(last, a)]


print("""module rig.prepared_regeneration_fixture
import nbt.tag.{Tag}

fn effect_id(name: String) -> i32? {
    return if name == "minecraft:regeneration" { some(9) } else { none }
}
""")
print(part(effects, "fn every(", "/// The effects, in their IDs' order"))
initial = part(effects, "pub struct Details", "    /// `update`: `take`")
a = initial.index("    // `isShorterDurationThan`.")
b = initial.index("    // `mapDuration`")
print(initial[:a] + initial[b:])
print(part(effects, "    /// `tickServer`'s count down", "    /// `withScaledDuration`"))
print(part(effects, "    /// It as `MobEffectInstance.CODEC`", "// `update` of `chain[k]`"))
print(part(effects, "fn details_of(", "/// The effects of the potion"))
print("""
struct Prepared {
    health: f32 = 10.0f32
    active: ActiveEffect? = none
}

fn save(e: ActiveEffect) -> Tag {
    let names: List<String> = [String(), String(), String(), String(), String(), String(), String(), String(), String(), String("regeneration")]
    return e.saved(names)
}

fn step(p: mut Prepared) {
    let current = p.active.take() else return
    var e = current
    if not e.remaining() { return }
    let most = 20.0f32
    let health = p.health
    let amp = e.amplifier()
    let count = e.duration()
    if every(count, 50, amp) {
""")
print(part(player, "            if health < most {", "        } else if kind == POISONS")
      .replace("heal(mut data, 1.0f32, most)", "p.health = (health + 1.0f32).max(0.0f32).min(most)"))
print("""
    }
    _ = e.tick_down()
    if e.remaining() { p.active = some(e) }
}

fn line(label: str, p: Prepared) {
    if let e = p.active {
        let hidden = if e.hidden.is_empty() { -1 } else { e.hidden[0].duration }
        println("{label}\t{p.health}\t{e.amplifier()}\t{e.duration()}\t{hidden}")
    } else {
        println("{label}\t{p.health}\t-1\t-1\t-1")
    }
}

fn main() {
    var source = ActiveEffect.new(9, 50, 1)
    source.hidden.push(Details { duration: 100, amplifier: 0 })
    var p = Prepared { active: ActiveEffect.read(save(source)) }
    line("saved", p)
    line("no-player-tick", p)
    step(mut p)
    line("normal", p)
    step(mut p)
    line("world-frozen", p)
    let effect = p.active!
    let saved = save(effect)
    var resumed = Prepared { health: p.health, active: ActiveEffect.read(saved) }
    line("restored", resumed)
    for _ in 0..48 { step(mut resumed) }
    line("promoted", resumed)
    step(mut resumed)
    line("heals", resumed)
    for _ in 0..49 { step(mut resumed) }
    line("expired", resumed)
}
""")
