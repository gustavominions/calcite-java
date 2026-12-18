#!/usr/bin/env python3
"""Use stock registries and Calcite's metadata writer with only its effect-appearance rule."""
from pathlib import Path
import re
import sys

src = Path(sys.argv[1]) / "src/world"
effects = (src / "effects.calx").read_text()
player = (src / "player_effects.calx").read_text()
color = re.search(r'ticking\("regeneration", BENEFICIAL, (\d+), effect, HEALS\)', effects)[1]


def method(text, start):
    return text[text.index(start):].split("\n    }", 1)[0] + "\n    }"


print("""module rig.prepared_regeneration_metadata
import protocol.ids.{packet_names}
import protocol.state.{State, Bound}
import protocol.wire.{Writer}
import registry.builtin.{builtin_entries}
import std.bytes.{hex}
import world.entity_data.{EFFECT_AMBIENCE, EFFECT_PARTICLES, EntityData, INVISIBLE_FLAG, SHARED_FLAGS, Value, player_data}

const INVISIBILITY: i32 = 13

struct EffectFacts {
    particle: i32
    color: i32
    colored: bool = true
}
impl EffectFacts {
""")
print(method(effects, "    pub fn particle_of").replace("pub fn", "fn"))
print("""}
struct LivingFacts { effects: List<EffectFacts> }
struct Details { visible: bool, ambient: bool }
struct Active { id: i32, now: Details }
struct PlayerEffects { list: List<Active> }
impl PlayerEffects {
    fn has(self, kind: i32) -> bool { return self.list.any(|e| e.id == kind) }
""")
print(method(player, "    pub fn update_invisibility").replace("pub fn", "fn"))
print("""}
fn id(names: List<String>, name: str) -> i32 {
    for i in 0..names.len() {
        if names[i] == name { return i32.wrap(i) }
    }
    panic("unknown fixture ID {name}")
}
fn show(label: str, data: mut EntityData, flags: (bool, bool)?, lf: LivingFacts, regen: i32) {
    var effects = List<Active>()
    if let (visible, ambient) = flags {
        effects.push(Active { id: regen, now: Details { visible: visible, ambient: ambient } })
    }
    PlayerEffects { list: effects }.update_invisibility(lf, mut data, false)
    let items = data.pack_dirty() else { println("{label} -"); return }
    var out = Writer.new()
    out.varint(id(packet_names(State.Play, Bound.Clientbound), "set_entity_data"))
    out.varint(300)
    out.raw(items)
    println("{label} {hex(out.into_bytes())}")
}
fn main() {
    let regen = id(builtin_entries(3), "regeneration")
    let particle = id(builtin_entries(10), "entity_effect")
    var effects = List<EffectFacts>()
    for _ in 0..u32.wrap(regen + 1) {
        effects.push(EffectFacts { particle: particle, color: """ + color + """ })
    }
    let lf = LivingFacts { effects: effects }
    var normal = player_data()
    show("normal", mut normal, some((true, false)), lf, regen)
    show("clear-normal", mut normal, none, lf, regen)
    var ambient = player_data()
    show("ambient", mut ambient, some((true, true)), lf, regen)
    show("ambient-refresh", mut ambient, some((true, true)), lf, regen)
    show("clear-ambient", mut ambient, none, lf, regen)
    show("stays-clear", mut ambient, none, lf, regen)
    var hidden = player_data()
    show("hidden-particles", mut hidden, some((false, false)), lf, regen)
}
""")
