#!/usr/bin/env python3
"""Use pinned native orb physics and entity-sidecar serialization in the prepared air case."""
import sys
from pathlib import Path

source = (Path(sys.argv[1]) / "src/test/experience_orb.calx").read_text()
world = source[source.index("fn full("):source.index("impl MobLight for World")]
print("""module rig.prepared_orb_anvil_fixture

import nbt.tag.{Tag}
import registry.builtin.{builtin_entries}
import registry.registry.{Registry}
import resources.identifier.{Identifier}
import server.log.{Entry}
import storage.entities.{write_entities}
import world.body.{BodyFacts, EntitySound}
import world.chunk.{BlockStates}
import world.collision.{CollisionBlocks}
import world.damage.{DamageTypes}
import world.entities.{EntityTicking}
import world.experience_orb.{ExperienceOrb, Follower}
import world.inside.{Rain, GatewayExit, Gateways}
import world.movement.{MovementStates}
import world.pos.{ChunkPos}
import worldgen.facts.{Facts}
""")
print(world)
print("""
fn bytes(name: str, orb: ExperienceOrb) {
    let root = write_entities(ChunkPos { x: 0, z: 0 }, some([orb.saved()]))!
    var out = List<u8>()
    root.write_unnamed(mut out)
    let digits: [rune; 16] = ['0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f']
    var hex = String()
    for b in out {
        hex.push(digits[usize(u32(b) >> 4)])
        hex.push(digits[usize(b & 15)])
    }
    println("{name} {hex}")
}

pub fn main() {
    let f = facts()
    let m = MovementStates.new(f)
    let t = BodyFacts.new(f)
    let w = World { stone: state(f, "minecraft:stone") }
    var orb = ExperienceOrb.new(301, 117, 7.75, 80.0, 2.25, 3)
    orb.body.vx = 0.125
    orb.body.vy = -0.0625
    orb.body.vz = 0.0
    orb.body.y_rot = 34.0f32
    orb.body.x_rot = 0.0f32
    orb.age = 5998
    bytes("initial", orb)
    var sounds = List<EntitySound>()
    let Tag.Compound(saved) = orb.saved() else panic("no orb saved")
    var lines = List<Entry>()
    var restored = ExperienceOrb.loaded(301, 121, saved, mut lines)!
    restored.tick_start(f, m, t, DamageTypes.vanilla(), w, -64, false, 12347)
    restored.tick_rest(f, m, t, DamageTypes.vanilla(), w, List<Follower>(), List<Follower>(), mut sounds)
    bytes("step", restored)
    restored.tick_start(f, m, t, DamageTypes.vanilla(), w, -64, false, 12348)
    restored.tick_rest(f, m, t, DamageTypes.vanilla(), w, List<Follower>(), List<Follower>(), mut sounds)
    if not restored.body.removed { panic("orb did not expire") }
    if write_entities(ChunkPos { x: 0, z: 0 }, none) != none { panic("empty orb chunk did not clear") }
    println("clear")
}
""")
